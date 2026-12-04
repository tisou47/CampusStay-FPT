package vn.fpt.campusstay.service.setting;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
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
 * Admin › System › Demo data › Demo clock (spec "demo clock" §5.3, "demo page redesign" §5.1), only when
 * {@code DEMO_TOOLS=true}: moves the application's time forward to a milestone of a published Term (or by an hour or a
 * day). The jump runs in the background: the clock stops once a day on its way and every scheduled job runs at each
 * stop, so what the milestones set off happens on its day. Each jump, its progress and what each job did are kept in
 * {@code sys_demo_jump}. Forward only; resetting a stage puts the clock back to real time and empties the log.
 */
@Service
public class DemoClockService {

    public record Milestone(String key, String termCode, String label, String labelVi, Instant at, boolean passed) {
    }

    /** What a job did over a jump; {@code processed} is the records it handled. */
    public record JobResult(String job, String labelVi, String labelEn, int processed, boolean ok, String error) {
    }

    /** {@code status}: Running, Done or Failed. Times are real time. */
    public record JumpView(String id, String target, String labelVi, String labelEn, Instant fromAt, Instant toAt,
            String status, int stopsTotal, int stopsDone, String currentJob, List<JobResult> results, Instant startedAt,
            Instant finishedAt, String by) {
    }

    /** A Term on the timeline: {@code role} N (in stay: its last milestones) or N1 (the next Term: all of them). */
    public record TermLine(String role, String code, String name, List<Milestone> milestones) {
    }

    /**
     * A step of the demo route ({@code db/demo/route.csv}) bound to the Terms loaded now: its milestone (null when no Term
     * has it), whether it passed, whether it is the next one, and the results of the jump that reached it.
     */
    public record RouteStep(int step, String kind, String stage, String milestoneKey, Instant at, String title,
            String titleVi, String happens, String happensVi, String see, String seeVi, String scenarios, boolean passed,
            boolean next, List<JobResult> evidence, String passedBy, String passedByEn) {
    }

    public record Status(long offsetSeconds, Instant demoNow, Instant realNow, List<Milestone> milestones,
            JumpView running, List<JumpView> jumps, List<TermLine> timeline, List<RouteStep> route,
            DemoLoadProgress.Load load) {
    }

    public record Started(String jumpId) {
    }

    static final String CONFIRMATION = "TUA";
    private static final String ACTION = "DEMO_CLOCK_SET";
    private static final Duration AFTER = Duration.ofMinutes(1);
    static final int MAX_STOPS = 60;
    private static final int LOG_SIZE = 50;
    private static final Logger log = LoggerFactory.getLogger(DemoClockService.class);
    private static final TypeReference<List<JobResult>> RESULTS = new TypeReference<>() {
    };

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
            new Column("results_published_at", false, "Round 1 results by", "Hạn công bố kết quả đợt 1"),
            new Column("round2_closes_at", false, "Round 2 registration closes", "Đóng đăng ký đợt 2"),
            new Column("round2_results_by", false, "Round 2 results by", "Hạn công bố kết quả đợt 2"),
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
    private final JsonMapper json;
    private final DemoLoadProgress loads;
    /** One jump at a time; taken by the request, released by the background run (or a reset's transaction). */
    private final Semaphore jumping = new Semaphore(1);
    /** A stage reset holds the permit (its jump answer says so). */
    private volatile boolean resetting;
    private final ExecutorService runner = Executors.newSingleThreadExecutor(r -> new Thread(r, "demo-clock"));

    DemoClockService(JdbcClient jdbc, DemoClock clock, @RealClock Clock realClock, DemoClockLoader loader,
            CurrentUser currentUser, AuditLog audit, PlatformTransactionManager txManager,
            List<CatchUpJob.Source> sources, ScheduledJobs scheduled, JsonMapper json, DemoLoadProgress loads) {
        this.loads = loads;
        this.scheduled = scheduled;
        this.jdbc = jdbc;
        this.clock = clock;
        this.realClock = realClock;
        this.loader = loader;
        this.currentUser = currentUser;
        this.audit = audit;
        this.json = json;
        this.tx = new TransactionTemplate(txManager);
        this.jobs = sources.stream().flatMap(s -> s.catchUpJobs().stream())
                .sorted(Comparator.comparingInt(CatchUpJob::order)).toList();
    }

    @PreDestroy
    void stop() {
        runner.shutdownNow();
    }

    public Status status() {
        requireTools();
        Instant now = clock.instant();
        List<JumpView> jumps = jdbc.sql("SELECT * FROM sys_demo_jump ORDER BY started_at DESC, id DESC LIMIT :n")
                .param("n", LOG_SIZE).query((rs, i) -> new JumpView(rs.getString("id"), rs.getString("target"),
                        rs.getString("label_vi"), rs.getString("label_en"), instant(rs.getTimestamp("from_at")),
                        instant(rs.getTimestamp("to_at")), label(rs.getString("status")), rs.getInt("stops_total"),
                        rs.getInt("stops_done"), rs.getString("current_job"),
                        json.readValue(rs.getString("results"), RESULTS), instant(rs.getTimestamp("started_at")),
                        instant(rs.getTimestamp("finished_at")), rs.getString("started_by")))
                .list();
        JumpView running = jumps.stream().filter(j -> j.status().equals("Running")).findFirst().orElse(null);
        Map<String, TermRef> terms = terms(now);
        List<Milestone> milestones = milestones(now, terms.values().stream().map(TermRef::id).toList());
        return new Status(clock.offset().toSeconds(), now, realClock.instant(), milestones, running, jumps,
                timeline(terms, milestones), route(terms, milestones, jumps), loads.current());
    }

    /** Starts a jump in the background; its progress and results show in {@link #status()}. */
    public Started jump(String to, String confirm) {
        requireTools();
        String target = to == null ? "" : to.trim();
        FieldErrors errors = new FieldErrors();
        errors.check(CONFIRMATION.equals(confirm == null ? null : confirm.trim()), "confirm", "Type TUA to confirm.");
        errors.check(!target.isEmpty(), "to", "Choose a milestone that has not passed.");
        errors.throwIfAny();
        String by = currentUser.get().email();
        if (loads.running()) {
            throw DemoResetService.loading();
        }
        if (!jumping.tryAcquire()) {
            throw resetting ? ApiException.conflict("DEMO_RESET_RUNNING",
                    "A stage is being loaded. Wait for it to end, then try again.") : running();
        }
        Plan plan;
        try {
            plan = tx.execute(status -> plan(target, by));
        } catch (RuntimeException e) {
            jumping.release();
            throw e;
        }
        runner.submit(() -> {
            try {
                run(plan);
            } finally {
                jumping.release();
            }
        });
        return new Started(Long.toString(plan.id()));
    }

    private record Plan(long id, Instant real, Instant from, Instant to, List<Instant> stops, String by) {
    }

    private Plan plan(String target, String by) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('campusstay.demo-clock'))").query(Object.class).list();
        Instant real = realClock.instant();
        // This request holds the only permit, so nothing runs: a RUNNING row is one whose end could not be written.
        jdbc.sql("UPDATE sys_demo_jump SET status = 'FAILED', finished_at = :at WHERE status = 'RUNNING'")
                .param("at", Timestamp.from(real)).update();
        long stored = jdbc.sql("SELECT offset_seconds FROM sys_demo_clock WHERE id = 1").query(Long.class).single();
        Instant now = real.plusSeconds(stored);
        String labelVi;
        String labelEn;
        Instant at;
        switch (target) {
            case "+1h" -> {
                at = now.plus(Duration.ofHours(1));
                labelVi = "+1 giờ";
                labelEn = "+1 hour";
            }
            case "+1d" -> {
                at = now.plus(Duration.ofDays(1));
                labelVi = "+1 ngày";
                labelEn = "+1 day";
            }
            default -> {
                Milestone m = milestones(now).stream().filter(x -> x.key().equals(target) && !x.passed()).findFirst()
                        .orElse(null);
                if (m == null) {
                    new FieldErrors().add("to", "Choose a milestone that has not passed.").throwIfAny();
                }
                at = m.at().plus(AFTER);
                labelVi = m.termCode() + " · " + m.labelVi();
                labelEn = m.termCode() + " · " + m.label();
            }
        }
        List<Instant> stops = stops(now, at);
        long id = jdbc.sql("""
                INSERT INTO sys_demo_jump (target, label_vi, label_en, from_at, to_at, status, stops_total, started_at,
                                           started_by)
                VALUES (:target, :vi, :en, :from, :to, 'RUNNING', :total, :at, :by) RETURNING id
                """).param("target", target).param("vi", labelVi).param("en", labelEn)
                .param("from", Timestamp.from(now)).param("to", Timestamp.from(at)).param("total", stops.size())
                .param("at", Timestamp.from(real)).param("by", by).query(Long.class).single();
        audit.record(ACTION, AuditLog.Tone.WARNING, "Demo clock", target, labelEn,
                Map.of("from", now.toString(), "to", at.toString(), "target", target));
        return new Plan(id, real, now, at, stops, by);
    }

    /** The background part of a jump: each stop moves the clock, then every job runs; progress is written as it goes. */
    private void run(Plan p) {
        Map<String, JobResult> totals = new LinkedHashMap<>();
        int done = 0;
        try {
            for (Instant stop : p.stops()) {
                long offset = Duration.between(p.real(), stop).toSeconds();
                tx.executeWithoutResult(s -> jdbc.sql("""
                        UPDATE sys_demo_clock SET offset_seconds = greatest(offset_seconds, :o), set_at = :at, set_by = :by
                        WHERE id = 1
                        """).param("o", offset).param("at", Timestamp.from(realClock.instant())).param("by", p.by())
                        .update());
                loader.load();
                for (CatchUpJob job : jobs) {
                    progress(p.id(), done, job.name(), totals);
                    JobResult r = runJob(job);
                    totals.merge(job.name(), r, (a, b) -> new JobResult(a.job(), a.labelVi(), a.labelEn(),
                            a.processed() + b.processed(), a.ok() && b.ok(), a.error() != null ? a.error() : b.error()));
                }
                done++;
            }
            finish(p.id(), done, totals, "DONE");
        } catch (RuntimeException | Error e) {
            log.error("Demo clock jump {} failed", p.id(), e);
            finish(p.id(), done, totals, "FAILED");
        }
    }

    private JobResult runJob(CatchUpJob job) {
        try {
            return new JobResult(job.name(), job.labelVi(), job.labelEn(),
                    scheduled.runCountingWaiting(job.name(), job.run()), true, null);
        } catch (RuntimeException e) {
            log.error("Demo clock catch-up: job {} failed", job.name(), e);
            return new JobResult(job.name(), job.labelVi(), job.labelEn(), 0, false, e.getClass().getSimpleName());
        }
    }

    private void progress(long id, int done, String job, Map<String, JobResult> totals) {
        tx.executeWithoutResult(s -> jdbc.sql("""
                UPDATE sys_demo_jump SET stops_done = :done, current_job = :job, results = CAST(:results AS jsonb)
                WHERE id = :id
                """).param("done", done).param("job", job).param("results", json.writeValueAsString(totals.values()))
                .param("id", id).update());
    }

    private void finish(long id, int done, Map<String, JobResult> totals, String status) {
        tx.executeWithoutResult(s -> jdbc.sql("""
                UPDATE sys_demo_jump SET stops_done = :done, current_job = NULL, results = CAST(:results AS jsonb),
                       status = :status, finished_at = :at
                WHERE id = :id
                """).param("done", done).param("results", json.writeValueAsString(totals.values()))
                .param("status", status).param("at", Timestamp.from(realClock.instant())).param("id", id).update());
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

    /**
     * Back to real time (a stage reset), in the caller's transaction; memory follows when it ends either way. A jump
     * running now ends first (its stops would set the offset again), and no jump starts until this transaction ends.
     */
    /** Whether a jump runs now (a stage load waits for none: it is refused). */
    public boolean jumpRunning() {
        return jumping.availablePermits() == 0;
    }

    public void resetOffset() {
        jumping.acquireUninterruptibly();
        resetting = true;
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            try {
                back();
            } finally {
                resetting = false;
                jumping.release();
            }
            return;
        }
        // Registered first, so the permit is given back however the transaction ends.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int completion) {
                resetting = false;
                jumping.release();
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

    /** The milestones of every published Term not checked out yet, and of the timeline's Terms N and N+1, oldest first. */
    private List<Milestone> milestones(Instant now) {
        return milestones(now, terms(now).values().stream().map(TermRef::id).toList());
    }

    private List<Milestone> milestones(Instant now, List<Long> keep) {
        LocalDate today = LocalDate.ofInstant(now, TimeConfig.CAMPUS_ZONE);
        List<Milestone> out = new ArrayList<>();
        for (Column c : COLUMNS) {
            String at = c.name().endsWith("_at") ? c.name()
                    : "((" + c.name() + (c.lastDay() ? " + TIME '23:59'" : " + TIME '00:00'")
                            + ") AT TIME ZONE 'Asia/Ho_Chi_Minh')";
            // The column names come from COLUMNS above, never from the request.
            jdbc.sql("SELECT id, code, " + at + " AS at FROM cfg_term WHERE status = 'PUBLISHED'"
                    + " AND (check_out_by >= :today OR id IN (:keep)) AND " + c.name() + " IS NOT NULL")
                    .param("today", java.sql.Date.valueOf(today)).param("keep", keep.isEmpty() ? List.of(-1L) : keep)
                    .query((rs, i) -> {
                        Instant when = rs.getTimestamp("at").toInstant();
                        return new Milestone(rs.getLong("id") + ":" + c.name(), rs.getString("code"), c.label(),
                                c.labelVi(), when, !when.plus(AFTER).isAfter(now));
                    }).list().forEach(out::add);
        }
        out.sort(Comparator.comparing(Milestone::at));
        return out;
    }

    private record TermRef(long id, String code, String name) {
    }

    /**
     * The Terms of the timeline, by role: N1 is the latest published Term with a requests window (the next Term); N is
     * the published Term before it. Without such a Term, N is the latest published Term already started.
     */
    private Map<String, TermRef> terms(Instant now) {
        Map<String, TermRef> out = new LinkedHashMap<>();
        TermRef next = jdbc.sql("""
                SELECT id, code, name FROM cfg_term WHERE status = 'PUBLISHED' AND requests_open_at IS NOT NULL
                ORDER BY stay_start DESC LIMIT 1
                """).query((rs, i) -> new TermRef(rs.getLong("id"), rs.getString("code"), rs.getString("name")))
                .optional().orElse(null);
        TermRef inStay = jdbc.sql("""
                SELECT id, code, name FROM cfg_term WHERE status = 'PUBLISHED'
                  AND stay_start < coalesce((SELECT stay_start FROM cfg_term WHERE id = :next), CAST(:today AS date) + 1)
                ORDER BY stay_start DESC LIMIT 1
                """).param("next", next == null ? -1L : next.id())
                .param("today", java.sql.Date.valueOf(LocalDate.ofInstant(now, TimeConfig.CAMPUS_ZONE)))
                .query((rs, i) -> new TermRef(rs.getLong("id"), rs.getString("code"), rs.getString("name")))
                .optional().orElse(null);
        if (inStay != null) {
            out.put("N", inStay);
        }
        if (next != null) {
            out.put("N1", next);
        }
        return out;
    }

    /** Term N shows its last milestones (end of stay, check-out); Term N+1 all of its own. */
    private static List<TermLine> timeline(Map<String, TermRef> terms, List<Milestone> milestones) {
        List<TermLine> out = new ArrayList<>();
        terms.forEach((role, term) -> out.add(new TermLine(role, term.code(), term.name(), milestones.stream()
                .filter(m -> m.key().startsWith(term.id() + ":"))
                .filter(m -> role.equals("N1") || m.key().endsWith(":stay_end") || m.key().endsWith(":check_out_by"))
                .toList())));
        return out;
    }

    private static List<RouteStep> route(Map<String, TermRef> terms, List<Milestone> milestones, List<JumpView> jumps) {
        List<DemoRoute.Row> rows = DemoRoute.read();
        List<Milestone> bound = new ArrayList<>();
        for (DemoRoute.Row r : rows) {
            TermRef term = terms.get(r.term());
            String key = r.kind().equals("milestone") && term != null ? term.id() + ":" + r.column() : null;
            bound.add(key == null ? null : milestones.stream().filter(x -> x.key().equals(key)).findFirst().orElse(null));
        }
        List<RouteStep> out = new ArrayList<>();
        boolean nextFound = false;
        for (int i = 0; i < rows.size(); i++) {
            DemoRoute.Row r = rows.get(i);
            Milestone m = bound.get(i);
            boolean passed = m != null && m.passed();
            boolean next = m != null && !passed && !nextFound;
            nextFound |= next;
            JumpView by = passed ? reachedBy(m, jumps) : null;
            // A jump's results show once, on the last step it reached; the steps it went past name it.
            boolean last = by != null && bound.stream().filter(x -> x != null && passedIn(by, x))
                    .max(Comparator.comparing(Milestone::at)).orElse(null) == m;
            boolean evidence = by != null && (m.key().equals(by.target()) || last && !targetsAStep(by, bound));
            out.add(new RouteStep(r.step(), r.kind(), r.stage(), m == null ? null : m.key(), m == null ? null : m.at(),
                    r.title(), r.titleVi(), r.happens(), r.happensVi(), r.see(), r.seeVi(), r.scenarios(), passed, next,
                    evidence ? by.results() : List.of(), by != null && !evidence ? by.labelVi() : null,
                    by != null && !evidence ? by.labelEn() : null));
        }
        return out;
    }

    /** The jump that went to this milestone, else the first one that went past it. */
    private static JumpView reachedBy(Milestone m, List<JumpView> jumps) {
        List<JumpView> done = jumps.stream().filter(j -> j.status().equals("Done")).toList();
        return done.stream().filter(j -> m.key().equals(j.target())).findFirst()
                .or(() -> done.reversed().stream().filter(j -> passedIn(j, m)).findFirst()).orElse(null);
    }

    private static boolean passedIn(JumpView j, Milestone m) {
        return j.fromAt() != null && j.toAt() != null && j.fromAt().isBefore(m.at()) && !j.toAt().isBefore(m.at());
    }

    private static boolean targetsAStep(JumpView j, List<Milestone> bound) {
        return bound.stream().anyMatch(x -> x != null && x.key().equals(j.target()));
    }

    private static ApiException running() {
        return ApiException.conflict("DEMO_JUMP_RUNNING", "A jump is running. Wait for it to end, then try again.");
    }

    private static String label(String status) {
        return switch (status) {
            case "RUNNING" -> "Running";
            case "DONE" -> "Done";
            default -> "Failed";
        };
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private void requireTools() {
        currentUser.require(Permission.CONFIGURE);
        if (!clock.enabled()) {
            throw ApiException.conflict("DEMO_TOOLS_OFF", "The demo tools are off on this server.");
        }
    }
}
