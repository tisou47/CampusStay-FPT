package vn.fpt.campusstay.service.assignment;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.fpt.campusstay.common.job.CatchUpJob;
import vn.fpt.campusstay.config.DemoClock;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.event.AllocationCreated;
import vn.fpt.campusstay.service.application.Applications;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.service.inventory.Inventory;

/**
 * Demo data that comes with the timeline (only with {@code DEMO_TOOLS=true}): when the demo clock passes a milestone,
 * the sample cases of the check-in flows appear, as if the team had done the work, without loading a stage. Each beat
 * acts once: what it finds already done (a student already placed, a report 1 already made, an inventory already
 * answered) is left as it is, so the presenter's own actions always win.
 * <ul>
 * <li>Results published (Term N+1): the named new students get their place, as a Manager would place them: se220004
 * and se220005 with their Balance unpaid (se220005 asked for a late check-in), the check-in cases with it paid.</li>
 * <li>Check-out deadline (Term N): report 1 of the Rooms they receive (pre-arrival inspection of Block A by
 * staffa02, a Worn desk that opened a repair); the Room of se210034 waits for its new door code.</li>
 * <li>Check-in opens (Term N+1): the real release gives the door codes and opens the inventories; then each case
 * takes its state: not started, Major, Minor, Staff visit.</li>
 * </ul>
 */
@Component
class DemoTimelineBeats implements CatchUpJob.Source {

    /** A named case: the student, the Bed asked for, whether the Balance is paid, the state of the inventory. */
    private record Case(String code, String room, String bed, boolean paid, String state) {
    }

    static final List<Case> CASES = List.of(
            new Case("SE220004", "D-903", "A", false, null),
            new Case("SE220005", "D-906", "A", false, "LATE"),
            new Case("SS220055", "A-1003", "B", true, "OPEN"),
            new Case("SA220014", "A-1010", "A", true, "MAJOR"),
            new Case("SE220406", "A-104", "B", true, "MINOR"),
            new Case("SE220020", "A-105", "C", true, "VISIT"),
            new Case("SE210034", "A-111", "F", true, "WAIT_CODE"));

    static final String RUN_NAME = "Kiểm tra phòng trước nhận phòng · Tòa A · ";

    private record Term(long id, String code, String name, Instant resultsAt, Instant balanceDueAt,
            LocalDate checkOutBy, LocalDate checkInStart, LocalDate checkInEnd) {
    }

    private static final Logger log = LoggerFactory.getLogger(DemoTimelineBeats.class);

    private final JdbcClient jdbc;
    private final DemoClock demoClock;
    private final Clock clock;
    private final HandoverCore core;
    private final Applications applications;
    private final Billing billing;
    private final Inventory inventory;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;

    DemoTimelineBeats(JdbcClient jdbc, DemoClock demoClock, Clock clock, HandoverCore core, Applications applications,
            Billing billing, Inventory inventory, ApplicationEventPublisher events, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.demoClock = demoClock;
        this.clock = clock;
        this.core = core;
        this.applications = applications;
        this.billing = billing;
        this.inventory = inventory;
        this.events = events;
        this.tx = new TransactionTemplate(txManager);
    }

    @Override
    public List<CatchUpJob> catchUpJobs() {
        if (!demoClock.enabled()) {
            return List.of();
        }
        // Placements and report 1 before the release (asg.release, 50); the inventories' states after it.
        return List.of(
                new CatchUpJob("demo.timeline", 45, "Dữ liệu demo của mốc (xếp chỗ, report 1)",
                        "Milestone demo data (places, report 1)", this::beforeRelease),
                new CatchUpJob("demo.timeline.inventories", 55, "Dữ liệu demo của mốc (biên bản nhận phòng)",
                        "Milestone demo data (check-in inventories)", this::afterRelease));
    }

    // ---------------------------------------------------------------- terms

    /** Term N+1 of the timeline: the latest published Term with a requests window; Term N the one before. */
    private Optional<Term> next() {
        return jdbc.sql("""
                SELECT * FROM cfg_term WHERE status = 'PUBLISHED' AND requests_open_at IS NOT NULL
                ORDER BY stay_start DESC LIMIT 1
                """).query((rs, i) -> term(rs)).optional();
    }

    private Optional<Term> previous(Term next) {
        return jdbc.sql("""
                SELECT * FROM cfg_term WHERE status = 'PUBLISHED' AND stay_start < (SELECT stay_start FROM cfg_term WHERE id = :id)
                ORDER BY stay_start DESC LIMIT 1
                """).param("id", next.id()).query((rs, i) -> term(rs)).optional();
    }

    private static Term term(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Term(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                instant(rs.getTimestamp("results_published_at")), instant(rs.getTimestamp("balance_due_at")),
                date(rs.getDate("check_out_by")), date(rs.getDate("check_in_start")), date(rs.getDate("check_in_end")));
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private static LocalDate date(java.sql.Date d) {
        return d == null ? null : d.toLocalDate();
    }

    private static Instant startOf(LocalDate day) {
        return day.atStartOfDay(TimeConfig.CAMPUS_ZONE).toInstant();
    }

    private static Instant endOf(LocalDate day) {
        return day.atTime(LocalTime.of(23, 59)).atZone(TimeConfig.CAMPUS_ZONE).toInstant();
    }

    // ---------------------------------------------------------------- beats

    int beforeRelease() {
        Instant now = Instant.now(clock);
        Term x = next().orElse(null);
        if (x == null) {
            return 0;
        }
        int done = 0;
        if (x.resultsAt() != null && !now.isBefore(x.resultsAt())) {
            for (Case c : CASES) {
                done += Boolean.TRUE.equals(tx.execute(s -> place(x, c, now))) ? 1 : 0;
            }
        }
        Term n = previous(x).orElse(null);
        if (n != null && n.checkOutBy() != null && now.isAfter(endOf(n.checkOutBy()))
                && (x.checkInStart() == null || now.isBefore(startOf(x.checkInStart()).plusSeconds(86_400 * 7)))) {
            done += tx.execute(s -> reportOne(x, now));
        }
        return done;
    }

    int afterRelease() {
        Instant now = Instant.now(clock);
        Term x = next().orElse(null);
        if (x == null || x.checkInStart() == null || now.isBefore(startOf(x.checkInStart()))) {
            return 0;
        }
        int done = 0;
        for (Case c : CASES) {
            if (c.state() != null && List.of("MAJOR", "MINOR", "VISIT").contains(c.state())) {
                done += Boolean.TRUE.equals(tx.execute(s -> answer(x, c, now))) ? 1 : 0;
            }
        }
        return done;
    }

    // ---------------------------------------------------------------- results: the named students' places

    private Long userId(String account) {
        return jdbc.sql("SELECT id FROM auth_user WHERE email = :e").param("e", account + "@fpt.edu.vn")
                .query(Long.class).optional().orElse(null);
    }

    /** Places the student as a Manager would (once: a student with any Allocation in the Term is left alone). */
    private boolean place(Term x, Case c, Instant now) {
        Long student = jdbc.sql("SELECT user_id FROM auth_student WHERE student_code = :c").param("c", c.code())
                .query(Long.class).optional().orElse(null);
        if (student == null || jdbc.sql("SELECT count(*) FROM asg_allocation WHERE term_id = :t AND student_id = :s")
                .param("t", x.id()).param("s", student).query(Long.class).single() > 0) {
            return false;
        }
        // Their live Application, else the latest one that expired or was cancelled (no live one exists then).
        Long app = jdbc.sql("""
                SELECT id FROM app_application WHERE term_id = :t AND student_id = :s
                ORDER BY (status NOT IN ('REJECTED', 'CANCELLED', 'EXPIRED')) DESC, id DESC LIMIT 1
                """).param("t", x.id()).param("s", student).query(Long.class).optional().orElse(null);
        if (app == null) {
            return false;
        }
        String status = jdbc.sql("SELECT status FROM app_application WHERE id = :id").param("id", app)
                .query(String.class).single();
        if (List.of("ALLOCATED", "FORFEITED", "REJECTED", "WAITLISTED").contains(status)) {
            return false;
        }
        Long manager = userId("manager01");
        Timestamp at = Timestamp.from(now);
        // Deposit paid and the Application approved: what the Manager's review would have done.
        jdbc.sql("""
                UPDATE bil_invoice SET status = 'PAID', paid_at = :at, payment_method = 'TRANSFER'
                WHERE application_id = :app AND type = 'DEPOSIT' AND status IN ('UNPAID', 'OVERDUE', 'AWAITING_CONFIRMATION')
                """).param("at", at).param("app", app).update();
        // An expired Application's Deposit Invoice is void (and stays so): the student paid a new one.
        jdbc.sql("""
                WITH v AS (SELECT * FROM bil_invoice WHERE application_id = :app AND type = 'DEPOSIT' AND status = 'VOID'
                           ORDER BY id DESC LIMIT 1),
                n AS (SELECT nextval(pg_get_serial_sequence('bil_invoice', 'id')) AS id)
                INSERT INTO bil_invoice (id, code, term_id, student_id, application_id, type, title, amount, status,
                                         transfer_content, issued_at, due_at, paid_at, payment_method, student_name,
                                         student_code, gender)
                OVERRIDING SYSTEM VALUE
                SELECT n.id, 'INV-' || t.code || '-' || lpad(n.id::text, greatest(6, length(n.id::text)), '0'), v.term_id,
                       v.student_id, v.application_id, 'DEPOSIT', v.title, v.amount, 'PAID',
                       'CSTAY' || lpad(n.id::text, greatest(6, length(n.id::text)), '0'), :at, :at, :at, 'TRANSFER',
                       v.student_name, v.student_code, v.gender
                FROM v CROSS JOIN n JOIN cfg_term t ON t.id = v.term_id
                WHERE NOT EXISTS (SELECT 1 FROM bil_invoice i WHERE i.application_id = :app AND i.type = 'DEPOSIT'
                                  AND i.status <> 'VOID')
                """).param("at", at).param("app", app).update();
        jdbc.sql("""
                UPDATE app_application SET status = 'APPROVED', submitted_at = coalesce(submitted_at, :at),
                       reviewed_by = coalesce(reviewed_by, :m), reviewed_at = coalesce(reviewed_at, :at), updated_at = :at
                WHERE id = :id
                """).param("at", at).param("m", manager).param("id", app).update();
        Applications.Candidate candidate = applications.find(app).orElseThrow();
        List<Inventory.BedSlot> free = inventory.assignableBeds(x.id());
        Inventory.BedSlot bed = free.stream().filter(b -> b.roomCode().equals(c.room()) && b.bedLabel().equals(c.bed()))
                .findFirst()
                .or(() -> free.stream().filter(b -> b.roomCode().equals(c.room())).findFirst())
                .or(() -> free.stream().filter(b -> b.block().equals(c.room().substring(0, 1))).findFirst())
                .orElse(null);
        if (bed == null) {
            log.warn("Demo timeline: no free Bed for {}", c.code());
            return false;
        }
        long allocation = jdbc.sql("""
                INSERT INTO asg_allocation (term_id, application_id, student_id, bed_id, source, allocated_at, allocated_by)
                VALUES (:t, :app, :s, :bed, 'MANUAL', :at, :m) RETURNING id
                """).param("t", x.id()).param("app", app).param("s", student).param("bed", bed.bedId())
                .param("at", at).param("m", manager).query(Long.class).single();
        applications.allocated(app, bed.roomCode(), bed.bedLabel());
        Instant due = x.balanceDueAt() != null && x.balanceDueAt().isAfter(now) ? x.balanceDueAt()
                : now.plusSeconds(86_400 * 7);
        long price = jdbc.sql("""
                SELECT coalesce((SELECT p.price FROM cfg_term_price p JOIN inv_room r ON r.room_type_id = p.room_type_id
                                 AND r.room_class_id = p.room_class_id WHERE p.term_id = :t AND r.id = :room), :fallback)
                """).param("t", x.id()).param("room", bed.roomId()).param("fallback", candidate.termPrice())
                .query(Long.class).single();
        Optional<Billing.IssuedInvoice> balance = billing.issueBalance(new Billing.BalanceRequest(x.id(), student, app,
                candidate.code(), allocation, bed.buildingId(), bed.roomCode(), price, candidate.depositAmount(), due));
        events.publishEvent(new AllocationCreated(allocation, student, x.name(), bed.roomCode(), bed.bedLabel(),
                balance.map(Billing.IssuedInvoice::dueAt).orElse(null)));
        if (c.paid()) {
            jdbc.sql("""
                    UPDATE bil_invoice SET status = 'PAID', paid_at = :at, payment_method = 'TRANSFER'
                    WHERE allocation_id = :a AND type = 'BALANCE' AND status <> 'VOID'
                    """).param("at", at).param("a", allocation).update();
        }
        if ("LATE".equals(c.state()) && x.checkInEnd() != null) {
            jdbc.sql("""
                    INSERT INTO asg_late_check_in (allocation_id, reason, requested_for, window_closed_at,
                                                   suggested_deadline, status, created_at, source)
                    VALUES (:a, 'Em bay từ Đà Nẵng ra sau đợt nhận phòng (đám cưới trong gia đình).', :day, :closed,
                            :day, 'PENDING', :at, 'ONLINE')
                    """).param("a", allocation).param("day", java.sql.Date.valueOf(x.checkInEnd().plusDays(5)))
                    .param("closed", Timestamp.from(endOf(x.checkInEnd()))).param("at", at).update();
        }
        return true;
    }

    private static String stateOf(String studentCode) {
        return CASES.stream().filter(c -> c.code().equals(studentCode)).findFirst().map(Case::state).orElse(null);
    }

    // ---------------------------------------------------------------- check-out deadline: report 1

    /**
     * The pre-arrival inspection of the Rooms the named students receive in Block A (report 1), by staffa02, made once.
     * Meters: the Room's latest reading plus the days it stood; the desk of the Minor case's Room is Worn and opened a
     * repair. The Room of the student who waits for a door code gets its door-code task.
     */
    private int reportOne(Term x, Instant now) {
        String name = RUN_NAME + x.code();
        if (jdbc.sql("SELECT count(*) FROM mnt_inspection_schedule WHERE name = :n").param("n", name)
                .query(Long.class).single() > 0) {
            return 0;
        }
        record Room(long roomId, long bedId, String code, String state) {
        }
        List<Room> rooms = jdbc.sql("""
                SELECT b.room_id, a.bed_id, r.code, s.student_code
                FROM asg_allocation a JOIN auth_student s ON s.user_id = a.student_id
                JOIN inv_bed b ON b.id = a.bed_id JOIN inv_room r ON r.id = b.room_id
                JOIN inv_building bl ON bl.id = r.building_id
                WHERE a.term_id = :t AND a.status = 'ACTIVE' AND bl.code = 'A' AND s.student_code IN (:codes)
                ORDER BY r.code
                """).param("t", x.id()).param("codes", CASES.stream().map(Case::code).toList())
                .query((rs, i) -> new Room(rs.getLong("room_id"), rs.getLong("bed_id"), rs.getString("code"),
                        stateOf(rs.getString("student_code"))))
                .list();
        if (rooms.isEmpty()) {
            return 0;
        }
        Long inspector = userId("staffa02");
        Long staffa01 = userId("staffa01");
        Timestamp at = Timestamp.from(now);
        long building = jdbc.sql("SELECT id FROM inv_building WHERE code = 'A'").query(Long.class).single();
        long schedule = jdbc.sql("""
                INSERT INTO mnt_inspection_schedule (building_id, name, checklist_family, scope, repeat, assignee_id,
                                                     due_within_days, create_requests, notify_residents, next_run_at,
                                                     status, created_at, kind)
                VALUES (:b, :n, 'DEMO_TURNOVER', 'INCOMING', 'ONCE', :i, 2, TRUE, FALSE, NULL, 'COMPLETED',
                        :created, 'PRE_ARRIVAL') RETURNING id
                """).param("b", building).param("n", name).param("i", inspector)
                .param("created", Timestamp.from(now.minusSeconds(86_400 * 5))).query(Long.class).single();
        long run = jdbc.sql("""
                INSERT INTO mnt_inspection_run (schedule_id, building_id, checklist_id, run_date, due_at, inspector_id,
                                                status, submitted_at, created_at)
                SELECT :s, :b, c.id, :day, :due, :i, 'SUBMITTED', :at, :created
                FROM mnt_checklist c WHERE c.family_key = 'DEMO_TURNOVER' AND c.status = 'PUBLISHED'
                ORDER BY c.id DESC LIMIT 1 RETURNING id
                """).param("s", schedule).param("b", building)
                .param("day", java.sql.Date.valueOf(LocalDate.ofInstant(now, TimeConfig.CAMPUS_ZONE)))
                .param("due", Timestamp.from(x.checkInStart() == null ? now.plusSeconds(86_400)
                        : startOf(x.checkInStart()).minusSeconds(60)))
                .param("i", inspector).param("at", Timestamp.from(now.minusSeconds(3_600)))
                .param("created", Timestamp.from(now.minusSeconds(6 * 3_600))).query(Long.class).single();
        int k = 0;
        for (Room room : rooms.stream().map(Room::roomId).distinct()
                .map(id -> rooms.stream().filter(r -> r.roomId() == id).findFirst().orElseThrow()).toList()) {
            Optional<InspectionRecords.Meters> last = core.baselineMeters(room.roomId());
            BigDecimal e = last.map(m -> m.electricity()).orElse(BigDecimal.valueOf(1000 + (room.roomId() % 97) * 7))
                    .add(BigDecimal.valueOf(12));
            BigDecimal w = last.map(m -> m.water()).orElse(BigDecimal.valueOf(30 + room.roomId() % 40))
                    .add(BigDecimal.ONE);
            Instant inspectedAt = now.minusSeconds(5 * 3_600 - 900L * k++);
            long ir = jdbc.sql("""
                    INSERT INTO mnt_inspection_room (run_id, room_id, status, inspected_at, electricity, water, inspected_by)
                    VALUES (:run, :room, 'INSPECTED', :at, :e, :w, :i) RETURNING id
                    """).param("run", run).param("room", room.roomId()).param("at", Timestamp.from(inspectedAt))
                    .param("e", e).param("w", w).param("i", inspector).query(Long.class).single();
            jdbc.sql("""
                    INSERT INTO mnt_inspection_result (inspection_room_id, item_id, result)
                    SELECT :ir, ci.id, 'PASS' FROM mnt_checklist_item ci
                    WHERE ci.checklist_id = (SELECT checklist_id FROM mnt_inspection_run WHERE id = :run)
                    """).param("ir", ir).param("run", run).update();
            // The first desk of the Minor case's Room is Worn (normal wear); every other item Good.
            Long worn = "MINOR".equals(room.state()) ? jdbc.sql("""
                    SELECT i.id FROM inv_furniture_item i JOIN inv_furniture_type ft ON ft.id = i.furniture_type_id
                    WHERE i.room_id = :room AND i.bed_id = :bed AND ft.code = 'DESK' AND i.status <> 'DISPOSED'
                    ORDER BY i.id LIMIT 1
                    """).param("room", room.roomId()).param("bed", room.bedId()).query(Long.class).optional().orElse(null)
                    : null;
            jdbc.sql("""
                    INSERT INTO mnt_inspection_room_check (inspection_room_id, check_key, result, condition, note)
                    SELECT :ir, 'FURNITURE:' || i.id, 'PASS', CASE WHEN i.id = :worn THEN 'WORN' ELSE 'GOOD' END,
                           CASE WHEN i.id = :worn THEN 'Hao mòn bình thường.' END
                    FROM inv_furniture_item i WHERE i.room_id = :room AND i.status <> 'DISPOSED'
                    """).param("ir", ir).param("worn", worn == null ? -1L : worn).param("room", room.roomId()).update();
            if (worn != null) {
                // Worn opens a repair too (user decision 27/11/2026), assigned to the one who found it.
                long request = jdbc.sql("""
                        INSERT INTO mnt_request (code, term_id, room_id, building_id, room_code, reporter_id, source, title,
                                                 description, category, location, urgency, priority, staff_may_enter,
                                                 status, assignee_id, sla_due_at, reported_at, furniture_item_id)
                        SELECT 'MR-DEMO-T' || :ir, :t, r.id, r.building_id, r.code, :i, 'INSPECTION',
                               ft.name || ' ' || f.asset_code || ' needs a repair', 'Failed in inspection INS-' || :run || '.',
                               'FURNITURE', 'ROOM', 'NORMAL', 'MEDIUM', TRUE, 'ASSIGNED', :i, :sla, :at, f.id
                        FROM inv_furniture_item f JOIN inv_furniture_type ft ON ft.id = f.furniture_type_id
                        JOIN inv_room r ON r.id = f.room_id WHERE f.id = :item RETURNING id
                        """).param("ir", ir).param("t", x.id()).param("i", inspector).param("run", run)
                        .param("sla", Timestamp.from(now.plusSeconds(2 * 86_400))).param("at", Timestamp.from(inspectedAt))
                        .param("item", worn).query(Long.class).single();
                jdbc.sql("UPDATE mnt_request SET code = 'MR-' || lpad(id::text, greatest(6, length(id::text)), '0') WHERE id = :id")
                        .param("id", request).update();
                jdbc.sql("""
                        UPDATE mnt_inspection_room_check SET created_request_id = :r
                        WHERE inspection_room_id = :ir AND check_key = 'FURNITURE:' || :item
                        """).param("r", request).param("ir", ir).param("item", worn).update();
                jdbc.sql("""
                        INSERT INTO mnt_request_event (request_id, actor_id, actor_role, text, internal, at)
                        VALUES (:r, :i, 'STAFF', 'Created from inspection INS-' || :run, FALSE, :at)
                        """).param("r", request).param("i", inspector).param("run", run)
                        .param("at", Timestamp.from(inspectedAt)).update();
                jdbc.sql("UPDATE inv_furniture_item SET condition = 'WORN', updated_at = :at, version = version + 1 WHERE id = :id")
                        .param("at", Timestamp.from(inspectedAt)).param("id", worn).update();
            }
            if ("WAIT_CODE".equals(room.state())) {
                jdbc.sql("""
                        INSERT INTO inv_door_code_task (room_id, reason, created_at)
                        SELECT :room, 'CHECK_OUT', :at
                        WHERE NOT EXISTS (SELECT 1 FROM inv_door_code_task WHERE room_id = :room AND done_at IS NULL)
                        """).param("room", room.roomId()).param("at", at).update();
            }
        }
        log.info("Demo timeline: report 1 of {} Rooms for {} (run {}, staffa01 {})", rooms.size(), x.code(), run, staffa01);
        return rooms.size();
    }

    // ---------------------------------------------------------------- check-in opens: the inventories' states

    /**
     * Files the inventory of a named case the way its student would (once: an inventory already answered is left
     * alone), then the real comparison decides; the visit case asks Staff to come to the Room.
     */
    private boolean answer(Term x, Case c, Instant now) {
        Long allocation = jdbc.sql("""
                SELECT a.id FROM asg_allocation a JOIN auth_student s ON s.user_id = a.student_id
                WHERE a.term_id = :t AND a.status = 'ACTIVE' AND s.student_code = :c
                """).param("t", x.id()).param("c", c.code()).query(Long.class).optional().orElse(null);
        if (allocation == null) {
            return false;
        }
        HandoverCore.Row h = core.ofAllocation(allocation, true).orElse(null);
        if (h == null || !"DRAFT".equals(h.status()) || h.baselineElectricity() == null
                || core.items(h.id()).stream().anyMatch(i -> i.condition() != null)) {
            return false;
        }
        HandoverCore.Alloc a = core.allocation(allocation).orElseThrow();
        String odd = switch (c.state()) {
            case "MAJOR" -> "WRD";
            case "MINOR" -> "DESK";
            default -> "";
        };
        String oddCondition = "MAJOR".equals(c.state()) ? "MISSING" : "DAMAGED";
        String note = "MAJOR".equals(c.state()) ? "Không có tủ quần áo cạnh giường em." : "Mặt bàn học bị nứt một góc.";
        jdbc.sql("""
                UPDATE asg_handover_item hi
                SET condition = CASE WHEN ft.code = :odd AND f.bed_id IS NOT NULL THEN :oc
                                     ELSE coalesce(hi.baseline_condition, 'GOOD') END,
                    note = CASE WHEN ft.code = :odd AND f.bed_id IS NOT NULL THEN :note END
                FROM inv_furniture_item f JOIN inv_furniture_type ft ON ft.id = f.furniture_type_id
                WHERE hi.handover_id = :h AND f.id = hi.furniture_item_id
                """).param("odd", odd).param("oc", oddCondition).param("note", note).param("h", h.id()).update();
        BigDecimal extra = switch (c.state()) {
            case "MAJOR" -> BigDecimal.valueOf(45);
            case "VISIT" -> BigDecimal.valueOf(38);
            default -> BigDecimal.valueOf(2);
        };
        Timestamp at = Timestamp.from(now);
        jdbc.sql("""
                UPDATE asg_handover SET electricity = baseline_electricity + :e, water = baseline_water + 0.1,
                       status = 'SUBMITTED', submitted_at = :at, version = version + 1
                WHERE id = :id
                """).param("e", extra).param("at", at).param("id", h.id()).update();
        HandoverComparison.Result result = core.compare(core.byId(h.id(), false).orElseThrow(), a);
        if ("MATCHED".equals(result.level())) {
            core.finalize(core.byId(h.id(), false).orElseThrow(), a, "STUDENT", null, now);
            return true;
        }
        if ("VISIT".equals(c.state())) {
            LocalDate today = LocalDate.ofInstant(now, TimeConfig.CAMPUS_ZONE);
            Instant four = today.atTime(16, 0).atZone(TimeConfig.CAMPUS_ZONE).toInstant();
            Instant visit = now.plusSeconds(2 * 3_600).isAfter(four)
                    ? today.plusDays(1).atTime(10, 0).atZone(TimeConfig.CAMPUS_ZONE).toInstant() : four;
            jdbc.sql("""
                    UPDATE asg_handover SET status = 'VERIFYING', verify_requested_at = :at, verify_requested_by = :by,
                           visit_at = :visit, version = version + 1
                    WHERE id = :id
                    """).param("at", at).param("by", userId("staffa01")).param("visit", Timestamp.from(visit))
                    .param("id", h.id()).update();
        }
        return true;
    }
}
