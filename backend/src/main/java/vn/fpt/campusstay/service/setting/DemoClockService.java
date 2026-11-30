package vn.fpt.campusstay.service.setting;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.common.job.CatchUpJob;
import vn.fpt.campusstay.common.job.ScheduledJobs;
import vn.fpt.campusstay.config.DemoClock;
import vn.fpt.campusstay.config.RealClock;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;

/**
 * Admin › System › Demo data › Demo clock (spec "demo clock" §5.3), only when {@code DEMO_TOOLS=true}: moves the
 * application's time forward to a milestone of a published Term (or by an hour or a day), then runs every scheduled
 * job once in business order, so what the milestone sets off happens now. Forward only; resetting a stage puts the
 * clock back to real time.
 */
@Service
public class DemoClockService {

    public record Milestone(String key, String termCode, String label, String labelVi, Instant at, boolean passed) {
    }

    public record LastJump(Instant at, String by, String target) {
    }

    public record Status(long offsetSeconds, Instant demoNow, Instant realNow, List<Milestone> milestones,
            LastJump last) {
    }

    /** {@code processed}: records the job handled; -1 when it was skipped because the scheduler was running it. */
    public record JobResult(String job, int processed, boolean ok, String error) {
    }

    public record Jump(Instant demoNow, List<JobResult> jobs) {
    }

    static final String CONFIRMATION = "TUA";
    private static final String ACTION = "DEMO_CLOCK_SET";
    private static final Duration AFTER = Duration.ofMinutes(1);
    static final int MAX_STOPS = 60;
    private static final Logger log = LoggerFactory.getLogger(DemoClockService.class);

    /** column, end of its day (a last day: 23:59), English and Vietnamese labels. */
    private record Column(String name, boolean lastDay, String label, String labelVi) {
    }

    private static final List<Column> COLUMNS = List.of(
            new Column("publish_at", false, "Term published", "Công bố kỳ"),
            new Column("requests_open_at", false, "M2 Next-Term requests open", "M2 Mở yêu cầu kỳ sau"),
            new Column("registration_opens_at", false, "Registration opens", "Mở đăng ký"),
            new Column("requests_close_at", false, "M3 Requests close", "M3 Đóng yêu cầu"),
            new Column("registration_closes_at", false, "Registration closes", "Đóng đăng ký"),
            new Column("decisions_due_at", false, "M4 Requests decided", "M4 Hạn duyệt yêu cầu"),
            new Column("results_published_at", false, "Results published", "Công bố kết quả"),
            new Column("reconciliation_due_at", false, "M5 Enrolled list reconciled", "M5 Hạn đối soát"),
            new Column("fees_issue_at", false, "M6 Next-Term fees issued", "M6 Phát hành phí kỳ sau"),
            new Column("fees_due_at", false, "M7 Next-Term fees due", "M7 Hạn phí kỳ sau"),
            new Column("balance_due_at", false, "Balance due", "Hạn tiền phòng còn lại"),
            new Column("check_in_start", false, "Check-in opens", "Mở nhận phòng"),
            new Column("check_in_end", true, "Check-in closes", "Hết hạn nhận phòng"),
            new Column("stay_end", true, "Stay ends", "Hết kỳ ở"),
            new Column("check_out_by", true, "Check-out deadline", "Hạn trả phòng"));

    private final JdbcClient jdbc;
    private final DemoClock clock;
    private final Clock realClock;
    private final DemoClockLoader loader;
    private final CurrentUser currentUser;
    private final AuditLog audit;
    private final TransactionTemplate tx;
    private final List<CatchUpJob> jobs;
    private final ScheduledJobs scheduled;
    private final java.util.concurrent.locks.ReentrantLock jumping = new java.util.concurrent.locks.ReentrantLock();

    DemoClockService(JdbcClient jdbc, DemoClock clock, @RealClock Clock realClock, DemoClockLoader loader,
            CurrentUser currentUser, AuditLog audit, PlatformTransactionManager txManager,
            List<CatchUpJob.Source> sources, ScheduledJobs scheduled) {
        this.scheduled = scheduled;
        this.jdbc = jdbc;
        this.clock = clock;
        this.realClock = realClock;
        this.loader = loader;
        this.currentUser = currentUser;
        this.audit = audit;
        this.tx = new TransactionTemplate(txManager);
        this.jobs = sources.stream().flatMap(s -> s.catchUpJobs().stream())
                .sorted(Comparator.comparingInt(CatchUpJob::order)).toList();
    }

    public Status status() {
        requireTools();
        Instant now = clock.instant();
        LastJump last = jdbc.sql("""
                SELECT at, actor_label, change ->> 'target' AS target FROM shared_audit_log
                WHERE action = :action ORDER BY at DESC, id DESC LIMIT 1
                """).param("action", ACTION)
                .query((rs, i) -> new LastJump(rs.getTimestamp("at").toInstant(), rs.getString("actor_label"),
                        rs.getString("target")))
                .optional().orElse(null);
        return new Status(clock.offset().toSeconds(), now, realClock.instant(), milestones(now), last);
    }

    public Jump jump(String to, String confirm) {
        requireTools();
        String target = to == null ? "" : to.trim();
        FieldErrors errors = new FieldErrors();
        errors.check(CONFIRMATION.equals(confirm == null ? null : confirm.trim()), "confirm", "Type TUA to confirm.");
        errors.check(!target.isEmpty(), "to", "Choose a milestone that has not passed.");
        errors.throwIfAny();
        String by = currentUser.get().email();
        // One jump at a time (one API server): a second Admin waits, then moves on from where the first ended.
        jumping.lock();
        try {
            Plan plan = tx.execute(status -> {
                jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('campusstay.demo-clock'))").query(Object.class).list();
                Instant real = realClock.instant();
                long stored = jdbc.sql("SELECT offset_seconds FROM sys_demo_clock WHERE id = 1").query(Long.class)
                        .single();
                Instant now = real.plusSeconds(stored);
                Instant at = switch (target) {
                    case "+1h" -> now.plus(Duration.ofHours(1));
                    case "+1d" -> now.plus(Duration.ofDays(1));
                    default -> milestones(now).stream().filter(m -> m.key().equals(target) && !m.passed())
                            .findFirst().map(m -> m.at().plus(AFTER)).orElse(null);
                };
                if (at == null) {
                    new FieldErrors().add("to", "Choose a milestone that has not passed.").throwIfAny();
                }
                audit.record(ACTION, AuditLog.Tone.WARNING, "Demo clock", target, target,
                        Map.of("from", now.toString(), "to", at.toString(), "target", target));
                return new Plan(real, now, at);
            });
            List<JobResult> results = new ArrayList<>();
            for (Instant stop : stops(plan.from(), plan.to())) {
                long offset = Duration.between(plan.real(), stop).toSeconds();
                tx.executeWithoutResult(status -> jdbc.sql("""
                        UPDATE sys_demo_clock SET offset_seconds = greatest(offset_seconds, :o), set_at = :at, set_by = :by
                        WHERE id = 1
                        """).param("o", offset).param("at", Timestamp.from(realClock.instant())).param("by", by)
                        .update());
                loader.load();
                results = merge(results, catchUp());
            }
            return new Jump(clock.instant(), results);
        } finally {
            jumping.unlock();
        }
    }

    private record Plan(Instant real, Instant from, Instant to) {
    }

    /**
     * Where the clock stops on its way: once a day (at most {@value #MAX_STOPS} stops, wider apart for longer jumps),
     * then the target. Jobs that act once per day they notice something (Utility debt warnings, payment reminders)
     * then keep their real dates.
     */
    static List<Instant> stops(Instant from, Instant to) {
        Duration total = Duration.between(from, to);
        Duration step = Duration.ofDays(1);
        if (total.dividedBy(step) > MAX_STOPS) {
            step = total.dividedBy(MAX_STOPS);
        }
        List<Instant> stops = new ArrayList<>();
        for (Instant at = from.plus(step); at.isBefore(to); at = at.plus(step)) {
            stops.add(at);
        }
        stops.add(to);
        return stops;
    }

    /** Sums each job's counts over the stops; a job is ok only when every stop was. */
    private static List<JobResult> merge(List<JobResult> sum, List<JobResult> next) {
        if (sum.isEmpty()) {
            return next;
        }
        List<JobResult> out = new ArrayList<>();
        for (int i = 0; i < next.size(); i++) {
            JobResult a = sum.get(i);
            JobResult b = next.get(i);
            out.add(new JobResult(a.job(), Math.max(0, a.processed()) + Math.max(0, b.processed()), a.ok() && b.ok(),
                    a.error() != null ? a.error() : b.error()));
        }
        return out;
    }

    /**
     * Back to real time (a stage reset), in the caller's transaction; memory follows when it ends either way. A jump
     * running now ends first (its stops would set the offset again), and no jump starts until this transaction ends.
     */
    public void resetOffset() {
        jumping.lock();
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            try {
                back();
            } finally {
                jumping.unlock();
            }
            return;
        }
        // Registered first, so the lock is released however the transaction ends.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int completion) {
                jumping.unlock();
            }
        });
        back();
    }

    private void back() {
        jdbc.sql("UPDATE sys_demo_clock SET offset_seconds = 0, set_at = NULL, set_by = NULL WHERE id = 1").update();
        clock.apply(Duration.ZERO);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int completion) {
                    loader.load();
                }
            });
        }
    }

    private List<JobResult> catchUp() {
        List<JobResult> results = new ArrayList<>();
        for (CatchUpJob job : jobs) {
            try {
                results.add(new JobResult(job.name(), scheduled.runCountingWaiting(job.name(), job.run()), true, null));
            } catch (RuntimeException e) {
                log.error("Demo clock catch-up: job {} failed", job.name(), e);
                results.add(new JobResult(job.name(), 0, false, e.getClass().getSimpleName()));
            }
        }
        return results;
    }

    /** The milestones of every published Term not checked out yet, oldest first. */
    private List<Milestone> milestones(Instant now) {
        LocalDate today = LocalDate.ofInstant(now, TimeConfig.CAMPUS_ZONE);
        List<Milestone> out = new ArrayList<>();
        for (Column c : COLUMNS) {
            String at = c.name().endsWith("_at") ? c.name()
                    : "((" + c.name() + (c.lastDay() ? " + TIME '23:59'" : " + TIME '00:00'")
                            + ") AT TIME ZONE 'Asia/Ho_Chi_Minh')";
            // The column names come from COLUMNS above, never from the request.
            jdbc.sql("SELECT id, code, " + at + " AS at FROM cfg_term WHERE status = 'PUBLISHED' AND check_out_by >= :today"
                    + " AND " + c.name() + " IS NOT NULL").param("today", java.sql.Date.valueOf(today))
                    .query((rs, i) -> {
                        Instant when = rs.getTimestamp("at").toInstant();
                        return new Milestone(rs.getLong("id") + ":" + c.name(), rs.getString("code"), c.label(),
                                c.labelVi(), when, !when.plus(AFTER).isAfter(now));
                    }).list().forEach(out::add);
        }
        out.sort(Comparator.comparing(Milestone::at));
        return out;
    }

    private void requireTools() {
        currentUser.require(Permission.CONFIGURE);
        if (!clock.enabled()) {
            throw ApiException.conflict("DEMO_TOOLS_OFF", "The demo tools are off on this server.");
        }
    }
}
