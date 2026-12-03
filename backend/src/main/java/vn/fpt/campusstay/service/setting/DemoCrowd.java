package vn.fpt.campusstay.service.setting;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import javax.imageio.ImageIO;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.common.job.CatchUpJob;
import vn.fpt.campusstay.config.DemoProperties;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.dto.PageQuery;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.Role;
import vn.fpt.campusstay.service.application.ApplicationReviewService;
import vn.fpt.campusstay.service.assignment.AssignmentService;
import vn.fpt.campusstay.service.assignment.DeskService;
import vn.fpt.campusstay.service.assignment.NextTermFeeService;
import vn.fpt.campusstay.service.assignment.StudentHandoverService;
import vn.fpt.campusstay.service.auth.ReconciliationService;
import vn.fpt.campusstay.service.billing.MeterService;
import vn.fpt.campusstay.service.billing.PaymentDeskService;
import vn.fpt.campusstay.service.inventory.DoorCodeService;
import vn.fpt.campusstay.service.maintenance.InspectionRunService;
import vn.fpt.campusstay.service.maintenance.InspectionScheduleService;
import vn.fpt.campusstay.service.request.NextTermRequestsService;

/**
 * The demo crowd: when the demo clock moves (Admin › Demo data), the many students and the Staff of the base data do
 * what people would have done by then, so every milestone of the timeline has data to show without loading a stage
 * (user decision 03/12/2026: the demo follows production's timeline from stage A, no reload of B or D).
 * <p>
 * It never acts for a scenario account (scenarios.csv and the students of db/demo/plan.sql) nor in a scenario Room,
 * and it leaves a few cases of each kind for the people giving the demo. Work a Manager shows live (deciding
 * requests, the assignment, the reconciliation) is done only when the clock passes the point where it must be done,
 * so it can still be shown before. Each step goes through the same services as the screens, as the account that
 * would do it, and is idempotent: a step that finds nothing to do does nothing.
 * <p>
 * Runs only in a jump of the demo clock (no schedule of its own), before the scheduled jobs of the same stop.
 */
@Component
class DemoCrowd implements CatchUpJob.Source {

    private static final Logger log = LoggerFactory.getLogger(DemoCrowd.class);

    static final String JOB = "demo.crowd";

    /** The students the scenarios use (db/demo/plan.sql demo_reserved): the crowd never acts for them. */
    static final Set<String> RESERVED_CODES = Set.of("SE210001", "SE210002", "SE210003", "SE210004", "SE210006",
            "SE210007", "SE210012", "SE210013", "SE210014", "SE210019", "SE210024", "SE210026", "SE200001",
            "SE200003", "SE200004", "SE200005", "SE200007", "SE200009", "SE200010", "SE220001", "SE220002",
            "SE220003", "SE220004", "SE220005", "SE220006", "SE220007", "SE220008", "SE220009", "SE220011",
            "SE220012", "SE220013");

    /** The Rooms the scenarios use (db/demo/plan.sql demo_rooms): the crowd leaves them to the demo. */
    static final List<String> DEMO_ROOMS = List.of("A-501", "A-502", "A-503", "A-505", "A-506", "A-507", "A-508",
            "A-509", "A-603", "A-605", "A-701", "A-702", "A-703", "A-704", "A-705", "A-801", "A-802", "A-803",
            "A-901", "A-902", "A-903", "A-904", "A-905", "E-501");

    /** Cases of each kind left in Block A for the people giving the demo (check-outs, report 1, door codes). */
    static final int LEFT_FOR_DEMO = 3;

    private static final String MANAGER = "manager01";

    private final JdbcClient jdbc;
    private final Clock clock;
    private final DemoProperties properties;
    private final DemoResetService reset;
    private final ApplicationReviewService reviews;
    private final NextTermRequestsService requests;
    private final AssignmentService assignments;
    private final ReconciliationService reconciliations;
    private final NextTermFeeService fees;
    private final PaymentDeskService payments;
    private final MeterService meters;
    private final DeskService desk;
    private final InspectionScheduleService schedules;
    private final InspectionRunService runs;
    private final DoorCodeService doorCodes;
    private final StudentHandoverService handovers;

    private byte[] picture;

    DemoCrowd(JdbcClient jdbc, Clock clock, DemoProperties properties, @Lazy DemoResetService reset,
            ApplicationReviewService reviews, NextTermRequestsService requests, AssignmentService assignments,
            ReconciliationService reconciliations, NextTermFeeService fees, PaymentDeskService payments,
            MeterService meters, DeskService desk, InspectionScheduleService schedules, InspectionRunService runs,
            DoorCodeService doorCodes, StudentHandoverService handovers) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.properties = properties;
        this.reset = reset;
        this.reviews = reviews;
        this.requests = requests;
        this.assignments = assignments;
        this.reconciliations = reconciliations;
        this.fees = fees;
        this.payments = payments;
        this.meters = meters;
        this.desk = desk;
        this.schedules = schedules;
        this.runs = runs;
        this.doorCodes = doorCodes;
        this.handovers = handovers;
    }

    @Override
    public List<CatchUpJob> catchUpJobs() {
        // Before the jobs (payments before the deadlines the jobs enforce), and again after them for what the jobs
        // opened at this stop (the check-in inventories of the door codes they released).
        return List.of(new CatchUpJob(JOB, 5, "Đám đông demo: sinh viên và nhân viên đại trà tự thao tác",
                        "Demo crowd: the other students and Staff do their part", this::run),
                new CatchUpJob(JOB_AFTER, 900, "Đám đông demo: nộp biên bản vừa mở",
                        "Demo crowd: inventories just opened", this::runAfter));
    }

    static final String JOB_AFTER = "demo.crowd.after";

    int runAfter() {
        if (!properties.tools()) {
            return 0;
        }
        principals.clear();
        Instant now = clock.instant();
        Set<Long> reserved = reservedStudents();
        int done = 0;
        for (Term t : terms()) {
            done += step("check-in inventories", () -> fileInventories(t, now, reserved));
        }
        return done;
    }

    // ------------------------------------------------------------------ the run

    record Term(long id, String code, Instant registrationOpens, Instant registrationCloses, Instant requestsClose,
            Instant decisionsDue, Instant results, Instant reconciliationDue, Instant feesIssue, Instant feesDue,
            Instant balanceDue, Instant stayEnd, Instant checkOutBy, Instant checkInStart, Instant checkInEnd) {
    }

    int run() {
        if (!properties.tools()) {
            return 0;
        }
        // A stage load creates the accounts again: read them afresh on each run.
        principals.clear();
        Instant now = clock.instant();
        Set<Long> reserved = reservedStudents();
        int done = 0;
        for (Term t : terms()) {
            done += step("review applications", () -> reviewApplications(t, now, reserved));
            done += step("decide next-Term requests", () -> decideRequests(t, now, reserved));
            done += step("assignment", () -> assign(t, now));
            done += step("reconciliation", () -> reconcile(t, now));
            done += step("next-Term fees", () -> issueFees(t, now));
            done += step("check-out", () -> checkOut(t, now, reserved));
            done += step("door codes", () -> rotateDoorCodes(t, now));
            done += step("pre-arrival inspection", () -> inspectBeforeArrival(t, now));
            done += step("check-in inventories", () -> fileInventories(t, now, reserved));
        }
        done += step("payments", () -> pay(now, reserved));
        done += step("meter readings", () -> closeMeters(now));
        return done;
    }

    private static int step(String name, Supplier<Integer> work) {
        try {
            return work.get();
        } catch (RuntimeException e) {
            log.warn("Demo crowd: {} stopped: {}", name, e.getMessage());
            return 0;
        }
    }

    private List<Term> terms() {
        return jdbc.sql("""
                SELECT * FROM cfg_term WHERE status = 'PUBLISHED' AND stay_end >= :since ORDER BY stay_start
                """).param("since", java.sql.Date.valueOf(today(clock.instant()).minusDays(30)))
                .query((rs, i) -> new Term(rs.getLong("id"), rs.getString("code"),
                        instant(rs.getTimestamp("registration_opens_at")), instant(rs.getTimestamp("registration_closes_at")),
                        instant(rs.getTimestamp("requests_close_at")), instant(rs.getTimestamp("decisions_due_at")),
                        instant(rs.getTimestamp("results_published_at")), instant(rs.getTimestamp("reconciliation_due_at")),
                        instant(rs.getTimestamp("fees_issue_at")), instant(rs.getTimestamp("fees_due_at")),
                        instant(rs.getTimestamp("balance_due_at")), endOf(rs.getDate("stay_end")),
                        endOf(rs.getDate("check_out_by")), startOf(rs.getDate("check_in_start")),
                        endOf(rs.getDate("check_in_end"))))
                .list();
    }

    // ------------------------------------------------------------------ registration and requests

    /** A Manager reviews the applications sent more than a day ago (bulk review, as on the Applications screen). */
    private int reviewApplications(Term t, Instant now, Set<Long> reserved) {
        if (t.registrationOpens() == null || now.isBefore(t.registrationOpens()) || pastOrNull(t.results(), now)) {
            return 0;
        }
        List<String> codes = jdbc.sql("""
                SELECT a.code FROM app_application a
                WHERE a.term_id = :t AND a.status IN ('SUBMITTED', 'UNDER_REVIEW') AND a.submitted_at <= :before
                  AND a.student_id NOT IN (:reserved)
                ORDER BY a.id
                """).param("t", t.id()).param("before", Timestamp.from(now.minus(Duration.ofDays(1))))
                .param("reserved", ids(reserved)).query(String.class).list();
        int done = 0;
        for (List<String> batch : batches(codes, 200)) {
            done += (int) as(MANAGER, () -> reviews.bulkReview(batch, "APPROVED")).approved();
        }
        return done;
    }

    /**
     * Next-Term requests: the crowd's are decided a day after the requests window closes; the scenarios' only when the
     * clock reaches the results, since the assignment cannot run while one is open.
     */
    private int decideRequests(Term t, Instant now, Set<Long> reserved) {
        if (t.requestsClose() == null || now.isBefore(t.requestsClose().plus(Duration.ofDays(1)))) {
            return 0;
        }
        boolean all = t.results() != null && !now.isBefore(t.results().minus(Duration.ofHours(1)));
        Set<String> reservedCodes = codesOf(reserved);
        List<NextTermRequestsService.Target> targets = as(MANAGER, () -> requests.open(t.id(), null, null)).items()
                .stream().filter(i -> all || !reservedCodes.contains(i.studentCode()))
                .map(i -> new NextTermRequestsService.Target(i.kind(), i.id())).toList();
        int done = 0;
        for (List<NextTermRequestsService.Target> batch : batches(targets, 200)) {
            done += (int) as(MANAGER, () -> requests.decide(batch, "APPROVED", "Approved (demo crowd)")).decided();
        }
        return done;
    }

    /**
     * The assignment of new students, just before the results are published, when a Manager has not run and committed
     * it: one real run, every Block committed.
     */
    private int assign(Term t, Instant now) {
        if (t.results() == null || now.isBefore(t.results().minus(Duration.ofHours(1)))) {
            return 0;
        }
        boolean waiting = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM app_application a WHERE a.term_id = :t AND a.status = 'APPROVED')
                """).param("t", t.id()).query(Boolean.class).single();
        String run = jdbc.sql("""
                SELECT r.id FROM asg_run r WHERE r.term_id = :t AND r.kind = 'REAL'
                  AND EXISTS (SELECT 1 FROM asg_run_block b WHERE b.run_id = r.id AND b.committed_at IS NULL)
                ORDER BY r.id DESC LIMIT 1
                """).param("t", t.id()).query(String.class).optional().map(id -> "RUN-" + id).orElse(null);
        if (run == null) {
            if (!waiting) {
                return 0;
            }
            run = as(MANAGER, () -> assignments.start(t.id(), false)).id();
        }
        String runCode = run;
        List<String> blocks = jdbc.sql("""
                SELECT bl.code FROM asg_run_block b JOIN inv_building bl ON bl.id = b.building_id
                WHERE b.run_id = :run AND b.committed_at IS NULL AND b.status IN ('REVIEW', 'RETURNED')
                ORDER BY bl.code
                """).param("run", Long.parseLong(runCode.substring(4))).query(String.class).list();
        int done = 0;
        for (String block : blocks) {
            try {
                as(MANAGER, () -> assignments.submit(runCode, block));
                done++;
            } catch (RuntimeException e) {
                log.warn("Demo crowd: Block {} of {} not committed: {}", block, runCode, e.getMessage());
            }
        }
        return done;
    }

    /** The enrolled list, an hour before the reconciliation deadline when no Manager uploaded one. */
    private int reconcile(Term t, Instant now) {
        if (t.reconciliationDue() == null || now.isBefore(t.reconciliationDue().minus(Duration.ofHours(1)))) {
            return 0;
        }
        boolean uploaded = jdbc.sql("SELECT EXISTS (SELECT 1 FROM auth_reconciliation WHERE term_id = :t)")
                .param("t", t.id()).query(Boolean.class).single();
        if (uploaded) {
            return 0;
        }
        StringBuilder csv = new StringBuilder("student_code,full_name,enrollment_status\n");
        jdbc.sql("""
                SELECT s.student_code FROM auth_student s JOIN auth_user u ON u.id = s.user_id
                WHERE u.status = 'ACTIVE' ORDER BY s.student_code
                """).query(String.class).list().forEach(c -> csv.append(c).append(",,Enrolled\n"));
        as(MANAGER, () -> reconciliations.upload(t.id(), "enrolled", "enrolled-list.csv",
                csv.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        return 1;
    }

    /** The next-Term fees, on their issue day when no Manager issued them. */
    private int issueFees(Term t, Instant now) {
        if (t.feesIssue() == null || now.isBefore(t.feesIssue()) || pastOrNull(t.feesDue(), now)) {
            return 0;
        }
        boolean issued = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM bil_invoice WHERE term_id = :t AND type = 'TERM_FEE')
                """).param("t", t.id()).query(Boolean.class).single();
        if (issued) {
            return 0;
        }
        return (int) as(MANAGER, () -> fees.issue(t.id())).issued();
    }

    // ------------------------------------------------------------------ payments

    /**
     * The crowd pays: most next-Term fees and Balances within a few days of their issue, most Utility Invoices within
     * a week; the rest stay unpaid and follow the timeline (released Beds, overdue Utility). A Manager confirms each
     * payment with the transfer receipt, as on Finance › Payments.
     */
    private int pay(Instant now, Set<Long> reserved) {
        List<String> due = jdbc.sql("""
                SELECT i.code FROM bil_invoice i
                WHERE i.status IN ('UNPAID', 'OVERDUE') AND i.type IN ('TERM_FEE', 'BALANCE', 'UTILITY')
                  AND i.student_id NOT IN (:reserved)
                  AND abs(hashtext('crowd-pays' || i.id)) % 100 < CASE i.type WHEN 'UTILITY' THEN 93 ELSE 90 END
                  AND i.issued_at + make_interval(days => 1 + abs(hashtext('crowd-day' || i.id)) % 4) <= :now
                  AND (i.due_at IS NULL OR i.due_at > :now)
                ORDER BY i.id
                """).param("reserved", ids(reserved)).param("now", Timestamp.from(now)).query(String.class).list();
        int done = 0;
        for (String code : due) {
            try {
                as(MANAGER, () -> {
                    payments.confirm(code, new PaymentDeskService.ConfirmCommand("DEMO-" + code, "receipt.png",
                            picture()));
                    return null;
                });
                done++;
            } catch (RuntimeException e) {
                log.debug("Demo crowd: {} not paid: {}", code, e.getMessage());
            }
        }
        return done;
    }

    // ------------------------------------------------------------------ Utility

    /**
     * Each month's meters, read by the Block's Staff two days after the month ends, then the period closed (Utility
     * Invoices issued). The month that is still running stays open for the demo.
     */
    private int closeMeters(Instant now) {
        LocalDate today = today(now);
        record Period(long id, String block) {
        }
        List<Period> open = jdbc.sql("""
                SELECT p.id, b.code FROM bil_meter_period p JOIN inv_building b ON b.id = p.building_id
                WHERE p.closed_at IS NULL AND p.period_end + 2 <= :today ORDER BY p.period_start, b.code
                """).param("today", java.sql.Date.valueOf(today))
                .query((rs, i) -> new Period(rs.getLong(1), rs.getString(2))).list();
        int done = 0;
        for (Period p : open) {
            String staff = staffOf(p.block());
            String id = Long.toString(p.id());
            try {
                as(staff, () -> {
                    for (int page = 1; ; page++) {
                        MeterService.ReadingsPage readings = meters.readings(id, null, PageQuery.of(page, 100));
                        for (MeterService.ReadingItem r : readings.items()) {
                            if (r.electricity().current() != null && r.water().current() != null) {
                                continue;
                            }
                            // From the latest value: a cut in the month (a handover) when there is one.
                            BigDecimal e = latest(r.electricity(), 1000);
                            BigDecimal w = latest(r.water(), 30);
                            int h = Math.abs((r.room() + id).hashCode()) % 30;
                            try {
                                meters.save(id, r.room(), e.add(BigDecimal.valueOf(5 + r.residents() * (235L + h))),
                                        w.add(BigDecimal.valueOf(1 + r.residents() * 14L)));
                            } catch (RuntimeException ex) {
                                log.debug("Demo crowd: reading of {} not saved: {}", r.room(), ex.getMessage());
                            }
                        }
                        if ((long) page * 100 >= readings.total()) {
                            break;
                        }
                    }
                    return meters.close(id);
                });
                done++;
            } catch (RuntimeException e) {
                log.warn("Demo crowd: meter period {} of Block {} not closed: {}", id, p.block(), e.getMessage());
            }
        }
        return done;
    }

    // ------------------------------------------------------------------ turnover

    /**
     * Leavers check out at the desk from the end of the stay: about 40 % on the first days, everyone by the
     * check-out deadline except a few in Block A, who become overdue for the demo. Readings and conditions as Staff
     * record them for a Room left in good order.
     */
    private int checkOut(Term t, Instant now, Set<Long> reserved) {
        if (t.stayEnd() == null || now.isBefore(t.stayEnd())) {
            return 0;
        }
        boolean deadline = t.checkOutBy() != null && !now.isBefore(t.checkOutBy().minus(Duration.ofHours(6)));
        record Leaver(long allocation, String block, String room, int h) {
        }
        List<Leaver> leavers = jdbc.sql("""
                SELECT a.id, bl.code AS block, r.code AS room, abs(hashtext('crowd-leaves' || a.id)) % 100 AS h
                FROM asg_allocation a JOIN inv_bed b ON b.id = a.bed_id JOIN inv_room r ON r.id = b.room_id
                JOIN inv_building bl ON bl.id = r.building_id
                WHERE a.term_id = :t AND a.status = 'ACTIVE' AND a.student_id NOT IN (:reserved)
                  AND r.code NOT IN (:rooms)
                  AND NOT EXISTS (SELECT 1 FROM asg_termination x WHERE x.allocation_id = a.id)
                  AND NOT EXISTS (SELECT 1 FROM asg_allocation n JOIN cfg_term nt ON nt.id = n.term_id
                                  WHERE n.student_id = a.student_id AND n.status = 'ACTIVE' AND nt.stay_start > :end)
                ORDER BY bl.code, r.code, a.id
                """).param("t", t.id()).param("reserved", ids(reserved)).param("rooms", DEMO_ROOMS)
                .param("end", java.sql.Date.valueOf(today(t.stayEnd())))
                .query((rs, i) -> new Leaver(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4))).list();
        Set<Long> kept = new HashSet<>();
        leavers.stream().filter(l -> l.block().equals("A")).limit(LEFT_FOR_DEMO).forEach(l -> kept.add(l.allocation()));
        int done = 0;
        for (Leaver l : leavers) {
            if (kept.contains(l.allocation()) || (!deadline && l.h() >= 40)) {
                continue;
            }
            String id = Long.toString(l.allocation());
            try {
                as(staffOf(l.block()), () -> {
                    DeskService.CheckOutDetail d = desk.checkOutDetail(id);
                    BigDecimal e = d.previousReading() == null || d.previousReading().electricity() == null
                            ? BigDecimal.valueOf(1000) : d.previousReading().electricity();
                    BigDecimal w = d.previousReading() == null || d.previousReading().water() == null
                            ? BigDecimal.valueOf(30) : d.previousReading().water();
                    return desk.checkOut(id, new DeskService.CheckOutCommand(e.add(BigDecimal.valueOf(120 + l.h())),
                            w.add(BigDecimal.valueOf(6)), true, true, 0L, false, null));
                });
                done++;
            } catch (RuntimeException e) {
                log.debug("Demo crowd: allocation {} not checked out: {}", id, e.getMessage());
            }
        }
        return done;
    }

    /**
     * New door codes for Rooms a resident left, from the end of the stay; scenario Rooms and one Room of Block A wait
     * for the demo.
     */
    private int rotateDoorCodes(Term t, Instant now) {
        if (t.stayEnd() == null || now.isBefore(t.stayEnd()) || pastOrNull(t.checkOutBy(), now.minus(Duration.ofDays(10)))) {
            return 0;
        }
        int done = 0;
        for (String block : blocks()) {
            String staff = staffOf(block);
            List<DoorCodeService.DoorCodeItem> toChange = as(staff,
                    () -> doorCodes.list(block, "Change needed", null, PageQuery.of(1, 100))).items().stream()
                    .filter(i -> !DEMO_ROOMS.contains(i.room()) && i.residents() == 0).toList();
            List<DoorCodeService.DoorCodeItem> left = block.equals("A") ? toChange.stream().limit(1).toList() : List.of();
            for (DoorCodeService.DoorCodeItem item : toChange) {
                if (left.contains(item)) {
                    continue;
                }
                try {
                    as(staff, () -> {
                        doorCodes.propose(item.room(), null);
                        doorCodes.confirm(item.room());
                        return null;
                    });
                    done++;
                } catch (RuntimeException e) {
                    log.debug("Demo crowd: door code of {} not changed: {}", item.room(), e.getMessage());
                }
            }
        }
        return done;
    }

    /**
     * Report 1 of the turnover: after the stay ends the Block's inspector finishes any earlier pre-arrival run, a
     * Manager starts one for the Rooms new residents will receive, and the inspector records them (most items Good, a
     * few Worn or Damaged, each Damaged one a repair). A few Rooms of Block A wait for the demo until the day before
     * check-in, when the run is completed and sent to the Managers.
     */
    private int inspectBeforeArrival(Term t, Instant now) {
        if (t.stayEnd() == null || now.isBefore(t.stayEnd())) {
            return 0;
        }
        record Schedule(long id, String block, long assignee) {
        }
        List<Schedule> list = jdbc.sql("""
                SELECT s.id, b.code, s.assignee_id FROM mnt_inspection_schedule s JOIN inv_building b ON b.id = s.building_id
                WHERE s.kind = 'PRE_ARRIVAL' AND s.status = 'ACTIVE' AND s.assignee_id IS NOT NULL ORDER BY b.code
                """).query((rs, i) -> new Schedule(rs.getLong(1), rs.getString(2), rs.getLong(3))).list();
        Instant next = jdbc.sql("""
                SELECT min(check_in_start) FROM cfg_term WHERE status = 'PUBLISHED' AND check_in_start > :end
                """).param("end", java.sql.Date.valueOf(today(t.stayEnd()))).query(java.sql.Date.class).optional()
                .map(d -> startOf(d)).orElse(null);
        if (next == null || !now.isBefore(next.plus(Duration.ofDays(1)))) {
            return 0;
        }
        boolean finish = !now.isBefore(next.minus(Duration.ofHours(12)));
        int done = 0;
        for (Schedule s : list) {
            String inspector = accountOf(s.assignee());
            // A run opened before the stay ended (the scenario's): finished and sent, so the turnover run can start.
            Long earlier = jdbc.sql("""
                    SELECT id FROM mnt_inspection_run WHERE schedule_id = :s AND status <> 'SUBMITTED' AND run_date <= :end
                    ORDER BY id LIMIT 1
                    """).param("s", s.id()).param("end", java.sql.Date.valueOf(today(t.stayEnd())))
                    .query(Long.class).optional().orElse(null);
            if (earlier != null) {
                done += inspectRun(inspector, earlier, 0, true);
            }
            Long turnover = jdbc.sql("""
                    SELECT id FROM mnt_inspection_run WHERE schedule_id = :s AND run_date > :end ORDER BY id DESC LIMIT 1
                    """).param("s", s.id()).param("end", java.sql.Date.valueOf(today(t.stayEnd())))
                    .query(Long.class).optional().orElse(null);
            if (turnover == null) {
                try {
                    String code = as(MANAGER, () -> schedules.runNow(Long.toString(s.id()))).runId();
                    turnover = Long.parseLong(code.replaceAll("\\D", ""));
                } catch (RuntimeException e) {
                    log.warn("Demo crowd: pre-arrival run of Block {} not started: {}", s.block(), e.getMessage());
                    continue;
                }
            }
            String status = jdbc.sql("SELECT status FROM mnt_inspection_run WHERE id = :id").param("id", turnover)
                    .query(String.class).single();
            if (!status.equals("SUBMITTED")) {
                done += inspectRun(inspector, turnover, finish || !s.block().equals("A") ? 0 : LEFT_FOR_DEMO, finish);
            }
        }
        return done;
    }

    /** Records the pending Rooms of a run but the last {@code leave}, then sends it when {@code submit}. */
    private int inspectRun(String inspector, long run, int leave, boolean submit) {
        String id = Long.toString(run);
        return as(inspector, () -> {
            InspectionRunService.RunView view = runs.runView(id).run();
            List<InspectionRunService.RoomItem> pending = new ArrayList<>();
            for (int page = 1; ; page++) {
                InspectionRunService.RoomsPage rooms = runs.rooms(id, PageQuery.of(page, 100));
                rooms.items().stream().filter(r -> r.inspectedAt() == null && r.meters() == null
                        && !"Done".equals(r.status()) && !"Not reachable".equals(r.status())).forEach(pending::add);
                if ((long) page * 100 >= rooms.total()) {
                    break;
                }
            }
            int done = 0;
            for (int i = 0; i < pending.size() - leave; i++) {
                InspectionRunService.RoomItem room = pending.get(i);
                List<InspectionRunService.Result> results = new ArrayList<>();
                if (view.checklist() != null) {
                    view.checklist().items().forEach(item -> results.add(
                            new InspectionRunService.Result(item.id(), "PASS", null, null, false, null)));
                }
                for (InspectionRunService.RoomCheck check : room.checks()) {
                    if (!check.kind().equals("furniture")) {
                        results.add(new InspectionRunService.Result(check.id(), "PASS", null, null, false, null));
                        continue;
                    }
                    int h = Math.abs(("inspected" + check.id()).hashCode()) % 30;
                    String condition = h == 0 ? "DAMAGED" : h <= 2 ? "WORN" : "GOOD";
                    results.add(new InspectionRunService.Result(check.id(), null,
                            condition.equals("DAMAGED") ? "Hư hỏng khi kiểm tra trước nhận phòng" : null, condition,
                            false, null));
                }
                InspectionRunService.Meters read = null;
                if (room.metersNeeded()) {
                    InspectionRunService.PreviousMeters p = room.previousMeters();
                    read = new InspectionRunService.Meters(
                            (p == null || p.electricity() == null ? BigDecimal.valueOf(1000) : p.electricity())
                                    .add(BigDecimal.valueOf(12)),
                            (p == null || p.water() == null ? BigDecimal.valueOf(30) : p.water()).add(BigDecimal.ONE),
                            false);
                }
                try {
                    runs.saveRoom(id, room.room(), results, read);
                    done++;
                } catch (RuntimeException e) {
                    log.debug("Demo crowd: room {} of run {} not recorded: {}", room.room(), id, e.getMessage());
                }
            }
            if (submit) {
                runs.submit(id, true);
            }
            return done;
        });
    }

    // ------------------------------------------------------------------ check-in inventories (report 2)

    /**
     * New residents file their check-in inventory over the check-in days: about half the same as report 1 (final at
     * once), some with one item Damaged or a meter far above the record (Staff review them), and about a third not
     * yet, so the deadline at the end of check-in still has work.
     */
    private int fileInventories(Term t, Instant now, Set<Long> reserved) {
        if (t.checkInStart() == null || now.isBefore(t.checkInStart()) || pastOrNull(t.checkInEnd(), now)) {
            return 0;
        }
        long day = Duration.between(t.checkInStart(), now).toDays();
        record Open(long handover, String account, int h, int k) {
        }
        List<Open> open = jdbc.sql("""
                SELECT h.id, split_part(u.email, '@', 1), abs(hashtext('crowd-files' || h.id)) % 100,
                       abs(hashtext('crowd-kind' || h.id)) % 100
                FROM asg_handover h JOIN asg_allocation a ON a.id = h.allocation_id JOIN auth_user u ON u.id = a.student_id
                JOIN inv_room r ON r.id = h.room_id
                WHERE a.term_id = :t AND h.status = 'DRAFT' AND a.student_id NOT IN (:reserved) AND r.code NOT IN (:rooms)
                ORDER BY h.id
                """).param("t", t.id()).param("reserved", ids(reserved)).param("rooms", DEMO_ROOMS)
                .query((rs, i) -> new Open(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getInt(4))).list();
        int done = 0;
        for (Open o : open) {
            // Who files by now: a share each day, at most 70 %; the rest are still to file (or late) for the demo.
            if (o.h() >= Math.min(70, 25 * (day + 1))) {
                continue;
            }
            // What they file, drawn apart from the day: every day brings each kind.
            String kind = o.k() < 70 ? "MATCHED" : o.k() < 85 ? "MINOR" : "MAJOR";
            try {
                fileOne(o.handover(), o.account(), kind);
                done++;
            } catch (RuntimeException e) {
                log.warn("Demo crowd: inventory {} not filed: {}", o.handover(), e.toString());
            }
        }
        return done;
    }

    private void fileOne(long handover, String account, String kind) {
        record Baseline(long item, String condition) {
        }
        List<Baseline> baseline = jdbc.sql("""
                SELECT furniture_item_id, baseline_condition FROM asg_handover_item
                WHERE handover_id = :h ORDER BY furniture_item_id
                """).param("h", handover).query((rs, i) -> new Baseline(rs.getLong(1), rs.getString(2))).list();
        Map<Long, String> answers = new HashMap<>();
        baseline.forEach(b -> answers.put(b.item(), b.condition() == null ? "GOOD" : b.condition()));
        Long damaged = null;
        if (kind.equals("MINOR")) {
            // Only an item report 1 recorded is compared: one without a record would make the inventory Matched.
            damaged = baseline.stream().filter(b -> "GOOD".equals(b.condition()) || "WORN".equals(b.condition()))
                    .map(Baseline::item).findFirst().orElse(null);
            if (damaged != null) {
                answers.put(damaged, "DAMAGED");
            }
        }
        record Meters(BigDecimal electricity, BigDecimal water) {
        }
        Meters base = jdbc.sql("SELECT baseline_electricity, baseline_water FROM asg_handover WHERE id = :h")
                .param("h", handover).query((rs, i) -> new Meters(rs.getBigDecimal(1), rs.getBigDecimal(2))).single();
        BigDecimal e = base.electricity() == null ? BigDecimal.valueOf(1000) : base.electricity();
        BigDecimal w = base.water() == null ? BigDecimal.valueOf(30) : base.water();
        if (kind.equals("MAJOR")) {
            e = e.add(BigDecimal.valueOf(45));
        }
        BigDecimal electricity = e;
        BigDecimal water = w;
        Long photoItem = damaged;
        as(account, () -> {
            StudentHandoverService.View view = handovers.mine();
            List<StudentHandoverService.ItemAnswer> items = view.items().stream()
                    .map(i -> new StudentHandoverService.ItemAnswer(i.itemId(),
                            answers.getOrDefault(number(i.itemId()), "GOOD"),
                            Long.valueOf(number(i.itemId())).equals(photoItem) ? "Hư khi nhận phòng" : null))
                    .toList();
            StudentHandoverService.SaveCommand cmd = new StudentHandoverService.SaveCommand(items, electricity, water);
            handovers.save(cmd);
            if (view.photosRequired()) {
                handovers.addPhoto(null, "meters.png", picture());
                if (photoItem != null) {
                    view.items().stream().filter(i -> Long.valueOf(number(i.itemId())).equals(photoItem)).findFirst()
                            .ifPresent(i -> handovers.addPhoto(i.itemId(), "item.png", picture()));
                }
            }
            return handovers.submit(cmd);
        });
    }

    // ------------------------------------------------------------------ helpers

    /** Runs {@code work} as the account, as if it had signed in (the services check roles and Blocks as usual). */
    private <T> T as(String account, Supplier<T> work) {
        AuthenticatedUser user = principal(account);
        SecurityContext before = SecurityContextHolder.getContext();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null,
                List.of(new SimpleGrantedAuthority(user.role().authority()))));
        SecurityContextHolder.setContext(context);
        try {
            return work.get();
        } finally {
            SecurityContextHolder.setContext(before);
        }
    }

    private final Map<String, AuthenticatedUser> principals = new HashMap<>();

    private synchronized AuthenticatedUser principal(String account) {
        return principals.computeIfAbsent(account.toLowerCase(Locale.ROOT), a -> {
            record Row(long id, String email, String name, Role role, String title, String locale, String code,
                    String verification) {
            }
            Row r = jdbc.sql("""
                    SELECT u.id, u.email, u.display_name, u.role, u.title, u.locale, s.student_code, s.verification
                    FROM auth_user u LEFT JOIN auth_student s ON s.user_id = u.id WHERE u.email = :email
                    """).param("email", a + "@fpt.edu.vn")
                    .query((rs, i) -> new Row(rs.getLong(1), rs.getString(2), rs.getString(3),
                            Role.valueOf(rs.getString(4)), rs.getString(5), rs.getString(6), rs.getString(7),
                            rs.getString(8)))
                    .optional().orElseThrow(() -> new IllegalStateException("No demo account " + a));
            Set<Long> blocks = switch (r.role()) {
                case STAFF -> Set.copyOf(jdbc.sql("SELECT building_id FROM auth_user_block WHERE user_id = :id")
                        .param("id", r.id()).query(Long.class).list());
                case MANAGER -> Set.copyOf(jdbc.sql("SELECT id FROM inv_building WHERE status = 'ACTIVE'")
                        .query(Long.class).list());
                default -> Set.of();
            };
            String verification = r.role() != Role.STUDENT ? null
                    : r.verification() != null ? r.verification() : AuthenticatedUser.NO_PROFILE;
            return new AuthenticatedUser(r.id(), r.email(), r.name(), r.role(), r.code(), r.title(), r.locale(), true,
                    verification, blocks, 0L);
        });
    }

    private String staffOf(String block) {
        return "staff" + block.toLowerCase(Locale.ROOT) + "01";
    }

    private String accountOf(long userId) {
        return jdbc.sql("SELECT split_part(email, '@', 1) FROM auth_user WHERE id = :id").param("id", userId)
                .query(String.class).single();
    }

    private List<String> blocks() {
        return jdbc.sql("SELECT code FROM inv_building WHERE status = 'ACTIVE' ORDER BY code").query(String.class).list();
    }

    /** The scenario students: the codes of db/demo/plan.sql and every student account of scenarios.csv. */
    private Set<Long> reservedStudents() {
        Set<String> codes = new HashSet<>(RESERVED_CODES);
        try {
            for (DemoResetService.Scenario s : reset.scenariosWithAccounts()) {
                for (String account : DemoAccountsService.accountsOf(s.account())) {
                    if (account.matches("^[a-z]{2}\\d{6}$")) {
                        codes.add(account.toUpperCase(Locale.ROOT));
                    }
                }
            }
        } catch (RuntimeException e) {
            log.warn("Demo crowd: scenario accounts not read: {}", e.getMessage());
        }
        Set<Long> ids = new HashSet<>(jdbc.sql("SELECT user_id FROM auth_student WHERE student_code IN (:codes)")
                .param("codes", List.copyOf(codes)).query(Long.class).list());
        // Everyone living in a scenario Room this Term or next.
        ids.addAll(jdbc.sql("""
                SELECT DISTINCT a.student_id FROM asg_allocation a JOIN inv_bed b ON b.id = a.bed_id
                JOIN inv_room r ON r.id = b.room_id WHERE r.code IN (:rooms) AND a.status = 'ACTIVE'
                """).param("rooms", DEMO_ROOMS).query(Long.class).list());
        return ids;
    }

    private Set<String> codesOf(Set<Long> students) {
        return Set.copyOf(jdbc.sql("SELECT student_code FROM auth_student WHERE user_id IN (:ids)")
                .param("ids", ids(students)).query(String.class).list());
    }

    private static List<Long> ids(Set<Long> ids) {
        return ids.isEmpty() ? List.of(-1L) : List.copyOf(ids);
    }

    private static <T> List<List<T>> batches(List<T> list, int size) {
        List<List<T>> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i += size) {
            out.add(list.subList(i, Math.min(list.size(), i + size)));
        }
        return out;
    }

    private static BigDecimal latest(MeterService.Meter m, long otherwise) {
        BigDecimal previous = m.previous() == null ? BigDecimal.valueOf(otherwise) : m.previous();
        return m.cut() != null && m.cut().value() != null && m.cut().value().compareTo(previous) > 0
                ? m.cut().value() : previous;
    }

    private static long number(String id) {
        String digits = id == null ? "" : id.replaceAll("\\D", "");
        return digits.isEmpty() ? -1 : Long.parseLong(digits);
    }

    private static boolean pastOrNull(Instant at, Instant now) {
        return at != null && !now.isBefore(at);
    }

    private static LocalDate today(Instant now) {
        return LocalDate.ofInstant(now, TimeConfig.CAMPUS_ZONE);
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private static Instant startOf(java.sql.Date d) {
        return d == null ? null : d.toLocalDate().atStartOfDay(TimeConfig.CAMPUS_ZONE).toInstant();
    }

    /** The end of a day that closes a period (stay end, check-out by, check-in end): 23:59 campus time. */
    private static Instant endOf(java.sql.Date d) {
        return d == null ? null : d.toLocalDate().plusDays(1).atStartOfDay(TimeConfig.CAMPUS_ZONE).toInstant()
                .minus(Duration.ofMinutes(1));
    }

    /** A small picture for receipts and inventory photos (the services refuse a payment or a photo without one). */
    private synchronized byte[] picture() {
        if (picture == null) {
            BufferedImage image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
            for (int x = 0; x < 8; x++) {
                for (int y = 0; y < 8; y++) {
                    image.setRGB(x, y, 0xF47B20);
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try {
                ImageIO.write(image, "png", out);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            picture = out.toByteArray();
        }
        return picture;
    }
}
