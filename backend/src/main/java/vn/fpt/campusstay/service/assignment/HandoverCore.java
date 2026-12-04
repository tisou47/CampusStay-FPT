package vn.fpt.campusstay.service.assignment;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.common.audit.Actor;
import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.event.CheckInInventoryFinal;
import vn.fpt.campusstay.event.FurnitureFoundDamaged;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.service.setting.Parameters;
import vn.fpt.campusstay.service.setting.TermCatalog;

/**
 * The check-in inventory's records (V78) and the rules both the student's and Staff's screens share: the Room's
 * baseline, the comparison and the finalisation (Utility start, damage found, desk check-in). Package-private: the
 * services call it inside their transactions.
 */
@Component
class HandoverCore {

    static final Map<String, String> STATUSES = Map.of("DRAFT", "Draft", "SUBMITTED", "Submitted", "VERIFYING",
            "Verifying", "FINAL", "Final", "CANCELLED", "Cancelled");
    static final Map<String, String> COMPARISONS = Map.of("MATCHED", "Matched", "MINOR", "Minor difference", "MAJOR",
            "Major difference");

    /** An inventory row. */
    record Row(long id, long allocationId, long roomId, String status, String source, Instant openedAt, Instant dueAt,
            Instant submittedAt, BigDecimal electricity, BigDecimal water, BigDecimal baselineElectricity,
            BigDecimal baselineWater, Instant baselineAt, String comparison, String comparisonNote,
            Instant verifyRequestedAt, Instant visitAt, Instant verifiedAt, BigDecimal verifiedElectricity,
            BigDecimal verifiedWater, String studentComment, String confirmReason, Instant finalizedAt,
            Long finalizedBy, Instant utilityFrom, String cancelledReason, String lateNote, Instant lateSubmittedAt,
            int remindersSent) {
    }

    /** One item of the inventory with what each side said. */
    /**
     * One item of the inventory with what each side said.
     *
     * @param baseline        report 1 as it was made (the snapshot); {@code repairCode}/{@code repairedAt} the request
     *                        from report 1 that repaired it since, if any
     * @param finalizedAt     when the inventory was made final, null before
     */
    record ItemRow(long itemId, String condition, String note, String baseline, String baselineSource,
            String verified, String verifiedNote, boolean preExisting, String repairCode, Instant repairedAt,
            Instant finalizedAt) {

        /** Whether report 1's request repaired the item at {@code at} (null = by now). */
        boolean repairedBy(Instant at) {
            return repairedAt != null && (at == null || !repairedAt.isAfter(at));
        }

        /** Report 1 as it stood at {@code at} (null = now): Good once its request repaired the item. */
        String recordAt(Instant at) {
            return baseline != null && repairedBy(at) ? "GOOD" : baseline;
        }

        /**
         * What counts: Staff's answer after a visit, else the student's, else the record's. A student who reported
         * what the record said (or nothing) while report 1's request was open counts as Good once it was repaired
         * before the Final (user decision 02/12/2026): the damage was the record's, and it is fixed. A different
         * condition the student found is theirs to answer for.
         */
        String finalCondition() {
            if (verified != null) {
                return verified;
            }
            if (repairedBy(finalizedAt) && (condition == null || condition.equals(baseline))) {
                return "GOOD";
            }
            return condition != null ? condition : baseline;
        }
    }

    record PhotoRow(long id, Long itemId, long fileId) {
    }

    /** The Allocation the inventory is for. */
    record Alloc(long id, long termId, long studentId, long bedId, String renewal, Instant codeReleasedAt,
            Instant residentAt, Instant checkedInAt, boolean handoverNeeded, Instant eligibleAt) {
    }

    /** The baseline of an item: its latest recorded condition. */
    record Baseline(String condition, String source, Instant at) {
    }

    private final JdbcClient jdbc;
    private final Inventory inventory;
    private final InspectionRecords inspections;
    private final Billing billing;
    private final Residences residences;
    private final Parameters parameters;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;
    private final Clock clock;
    private final TermCatalog terms;

    HandoverCore(JdbcClient jdbc, Inventory inventory, InspectionRecords inspections, Billing billing,
            Residences residences, Parameters parameters, ApplicationEventPublisher events, AuditLog audit,
            Clock clock, TermCatalog terms) {
        this.terms = terms;
        this.jdbc = jdbc;
        this.inventory = inventory;
        this.inspections = inspections;
        this.billing = billing;
        this.residences = residences;
        this.parameters = parameters;
        this.events = events;
        this.audit = audit;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- reads

    Optional<Alloc> allocation(long allocationId) {
        return jdbc.sql("SELECT * FROM asg_allocation WHERE id = :id").param("id", allocationId)
                .query((rs, i) -> alloc(rs)).optional();
    }

    /** The live inventory of the Allocation (not cancelled), if any. */
    Optional<Row> ofAllocation(long allocationId, boolean lock) {
        return jdbc.sql("SELECT * FROM asg_handover WHERE allocation_id = :a AND status <> 'CANCELLED'"
                + (lock ? " FOR UPDATE" : "")).param("a", allocationId).query((rs, i) -> row(rs)).optional();
    }

    Optional<Row> byId(long id, boolean lock) {
        return jdbc.sql("SELECT * FROM asg_handover WHERE id = :id" + (lock ? " FOR UPDATE" : "")).param("id", id)
                .query((rs, i) -> row(rs)).optional();
    }

    List<ItemRow> items(long handoverId) {
        return jdbc.sql("""
                SELECT i.*, h.finalized_at FROM asg_handover_item i JOIN asg_handover h ON h.id = i.handover_id
                WHERE i.handover_id = :h ORDER BY i.furniture_item_id
                """)
                .param("h", handoverId)
                .query((rs, i) -> new ItemRow(rs.getLong("furniture_item_id"), rs.getString("condition"),
                        rs.getString("note"), rs.getString("baseline_condition"), rs.getString("baseline_source"),
                        rs.getString("verified_condition"), rs.getString("verified_note"), rs.getBoolean("pre_existing"),
                        rs.getString("baseline_repair_code"), instant(rs, "baseline_repaired_at"),
                        instant(rs, "finalized_at")))
                .list();
    }

    List<PhotoRow> photos(long handoverId) {
        return jdbc.sql("SELECT id, furniture_item_id, file_id FROM asg_handover_photo WHERE handover_id = :h ORDER BY id")
                .param("h", handoverId)
                .query((rs, i) -> new PhotoRow(rs.getLong("id"), rs.getObject("furniture_item_id", Long.class),
                        rs.getLong("file_id")))
                .list();
    }

    /** The items the student answers for: the items of their Bed and the Room's shared items (by Bed, type). */
    List<Inventory.FurnitureLine> linesFor(long roomId, long bedId) {
        return inventory.furnitureLines(roomId).stream()
                .filter(l -> !l.personal() || l.bedId() == null || l.bedId() == bedId).toList();
    }

    /**
     * The latest recorded condition of each item of the Room: a finished inspection, a final inventory of another
     * student or a check-out, whichever is the latest.
     */
    Map<Long, Baseline> baselines(long roomId, long exceptHandover) {
        Map<Long, Baseline> result = new HashMap<>();
        inspections.latestConditions(roomId)
                .forEach((item, c) -> keep(result, item, new Baseline(c.condition(), "INSPECTION", c.at())));
        jdbc.sql("""
                SELECT i.furniture_item_id, coalesce(i.verified_condition, i.condition) AS condition, h.finalized_at
                FROM asg_handover_item i JOIN asg_handover h ON h.id = i.handover_id
                WHERE h.room_id = :room AND h.status = 'FINAL' AND h.id <> :except
                  AND coalesce(i.verified_condition, i.condition) IS NOT NULL
                """).param("room", roomId).param("except", exceptHandover)
                .query((rs, i) -> Map.entry(rs.getLong("furniture_item_id"),
                        new Baseline(rs.getString("condition"), "HANDOVER", rs.getTimestamp("finalized_at").toInstant())))
                .list().forEach(e -> keep(result, e.getKey(), e.getValue()));
        List<Long> beds = inventory.bedsOfRoom(roomId).stream().map(Inventory.BedSlot::bedId).toList();
        if (!beds.isEmpty()) {
            jdbc.sql("""
                    SELECT d.furniture_item_id, d.condition, c.completed_at
                    FROM asg_check_out_damage d JOIN asg_check_out c ON c.id = d.check_out_id
                    JOIN asg_allocation a ON a.id = c.allocation_id
                    WHERE a.bed_id IN (:beds) AND c.status = 'COMPLETED' AND d.condition IS NOT NULL
                    """).param("beds", beds)
                    .query((rs, i) -> Map.entry(rs.getLong("furniture_item_id"),
                            new Baseline(rs.getString("condition"), "CHECK_OUT",
                                    rs.getTimestamp("completed_at").toInstant())))
                    .list().forEach(e -> keep(result, e.getKey(), e.getValue()));
        }
        return result;
    }

    private static void keep(Map<Long, Baseline> result, long item, Baseline candidate) {
        Baseline current = result.get(item);
        if (current == null || candidate.at().isAfter(current.at())) {
            result.put(item, candidate);
        }
    }

    /** The Room's latest meters: a meter reading of Billing or an inspection, whichever is higher (meters only grow). */
    Optional<InspectionRecords.Meters> baselineMeters(long roomId) {
        Optional<InspectionRecords.Meters> inspected = inspections.latestMeters(roomId);
        Optional<InspectionRecords.Meters> billed = billing.lastReading(roomId).map(r -> new InspectionRecords.Meters(
                r.electricity(), r.water(), r.date().atStartOfDay(TimeConfig.CAMPUS_ZONE).toInstant()));
        if (inspected.isEmpty()) {
            return billed;
        }
        if (billed.isEmpty()) {
            return inspected;
        }
        return inspected.get().electricity().compareTo(billed.get().electricity()) >= 0 ? inspected : billed;
    }

    /**
     * Refuses meter readings that cannot be right against the Room's record (Report 1, the staff inspection before
     * arrival, or Billing's latest reading, whichever is higher): meters only go up, so a reading lower than the
     * record by more than {@code handover.*_below_tolerance} is refused, and one higher than the record plus the use
     * accepted since it plus {@code handover.*_max_above} (0: no limit) is refused as a typo. Anything in between is
     * compared afterwards ({@link HandoverComparison}: beyond the accepted use is a Major difference).
     *
     * @param forStaff Staff may see the record's numbers in the message; a student never does
     */
    void checkReadings(Row h, BigDecimal electricity, BigDecimal water, boolean forStaff) {
        BigDecimal baseE = h.baselineElectricity();
        BigDecimal baseW = h.baselineWater();
        Optional<Billing.MeterValue> last = billing.lastReading(h.roomId());
        if (last.isPresent()) {
            baseE = baseE == null ? last.get().electricity() : baseE.max(last.get().electricity());
            baseW = baseW == null ? last.get().water() : baseW.max(last.get().water());
        }
        // The typo limit comes on top of the use accepted for the person-hours lived in the Room since the reading, so a
        // Room lived in for weeks is never refused for its normal use.
        long hours = personHours(h.roomId(), h.baselineAt(), Instant.now(clock));
        BigDecimal useE = HandoverComparison.allowed(parameters.decimalValue("handover.electricity_tolerance"),
                parameters.decimalValue("handover.electricity_per_person_hour"), hours, 1);
        BigDecimal useW = HandoverComparison.allowed(parameters.decimalValue("handover.water_tolerance"),
                parameters.decimalValue("handover.water_per_person_hour"), hours, 1);
        FieldErrors errors = new FieldErrors();
        checkReading(errors, "electricity", "kWh", electricity, baseE,
                parameters.decimalValue("handover.electricity_below_tolerance"), useE,
                parameters.decimalValue("handover.electricity_max_above"), forStaff);
        checkReading(errors, "water", "m³", water, baseW, parameters.decimalValue("handover.water_below_tolerance"),
                useW, parameters.decimalValue("handover.water_max_above"), forStaff);
        errors.throwIfAny();
    }

    private static void checkReading(FieldErrors errors, String field, String unit, BigDecimal value, BigDecimal base,
            BigDecimal belowTolerance, BigDecimal use, BigDecimal maxAbove, boolean forStaff) {
        if (value == null || base == null) {
            return;
        }
        BigDecimal floor = base.subtract(belowTolerance.max(BigDecimal.ZERO));
        String record = forStaff ? " (" + base.stripTrailingZeros().toPlainString() + " " + unit + ")" : "";
        if (value.compareTo(floor) < 0) {
            errors.check(false, field, forStaff
                    ? "The reading is lower than the Room's record" + record
                            + ": meters only go up. Read the meter again; if it was replaced, record it in an inspection."
                    : "The reading cannot be lower than the meter's previous reading. Please check the meter in the Room again.");
            return;
        }
        if (maxAbove.signum() > 0 && value.compareTo(base.add(use).add(maxAbove)) > 0) {
            errors.check(false, field, forStaff
                    ? "The reading is far above the Room's record" + record + ". Check it for a typo."
                    : "The reading is far above the meter's previous reading. Check it for a typo.");
        }
    }

    /** The other students' final inventories of the Room, for prefilling shared items: item id → condition. */
    Map<Long, String> roommateAnswers(long roomId, long exceptAllocation) {
        Map<Long, String> answers = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT DISTINCT ON (i.furniture_item_id) i.furniture_item_id,
                       coalesce(i.verified_condition, i.condition) AS condition
                FROM asg_handover_item i JOIN asg_handover h ON h.id = i.handover_id
                JOIN asg_allocation a ON a.id = h.allocation_id
                WHERE h.room_id = :room AND h.status = 'FINAL' AND h.source <> 'AUTO' AND h.allocation_id <> :me
                  AND a.status = 'ACTIVE' AND coalesce(i.verified_condition, i.condition) IS NOT NULL
                ORDER BY i.furniture_item_id, h.finalized_at DESC
                """).param("room", roomId).param("me", exceptAllocation)
                .query((rs, i) -> Map.entry(rs.getLong("furniture_item_id"), rs.getString("condition"))).list()
                .forEach(e -> answers.put(e.getKey(), e.getValue()));
        return answers;
    }

    // ---------------------------------------------------------------- writes

    /**
     * A new inventory for the Allocation: its items with their baseline, and the Room's meters before it. It is due at
     * the end of the Term's check-in period (user decision 25/11/2026: the Admin's "check-in until" day); a student
     * who receives the Room after that day (an approved late check-in) has {@code handover.submit_hours}.
     */
    long open(Alloc a, Inventory.BedSlot bed, Instant now) {
        Instant due = dueOf(a, now);
        Optional<InspectionRecords.Meters> meters = baselineMeters(bed.roomId());
        long id = jdbc.sql("""
                INSERT INTO asg_handover (allocation_id, room_id, status, opened_at, due_at, baseline_electricity,
                                          baseline_water, baseline_at)
                VALUES (:a, :room, 'DRAFT', :now, :due, :e, :w, :at) RETURNING id
                """).param("a", a.id()).param("room", bed.roomId()).param("now", Timestamp.from(now))
                .param("due", Timestamp.from(due)).param("e", meters.map(InspectionRecords.Meters::electricity).orElse(null))
                .param("w", meters.map(InspectionRecords.Meters::water).orElse(null))
                .param("at", meters.map(m -> Timestamp.from(m.at())).orElse(null)).query(Long.class).single();
        Map<Long, Baseline> baselines = baselines(bed.roomId(), id);
        for (Inventory.FurnitureLine line : linesFor(bed.roomId(), bed.bedId())) {
            Baseline b = baselines.get(line.id());
            jdbc.sql("""
                    INSERT INTO asg_handover_item (handover_id, furniture_item_id, baseline_condition, baseline_source)
                    VALUES (:h, :item, :condition, :source)
                    """).param("h", id).param("item", line.id()).param("condition", b == null ? null : b.condition())
                    .param("source", b == null ? null : b.source()).update();
        }
        return id;
    }

    /** Report 2 is due at the end of the Term's check-in period or approved late check-in day (23:59), else after submit_hours. */
    private Instant dueOf(Alloc a, Instant now) {
        Instant fallback = now.plus(Duration.ofHours(parameters.intValue("handover.submit_hours")));
        return dueFor(a)
                .map(end -> end.minusSeconds(1))
                .filter(end -> end.isAfter(now)).orElse(fallback);
    }

    /**
     * The check-in inventory deadline (owner decision 25/11/2026): the end of the Term's last check-in day, or of the
     * arrival deadline of an approved late check-in when that is later. Empty when the Term has no check-in end.
     */
    Optional<Instant> dueFor(Alloc a) {
        LocalDate end = terms.findPublished(a.termId()).map(t -> t.checkInEnd())
                .orElse(null);
        LocalDate late = lateArrival(a.id()).orElse(null);
        LocalDate day = end == null ? late : late != null && late.isAfter(end) ? late : end;
        return Optional.ofNullable(day).map(d -> d.plusDays(1).atStartOfDay(TimeConfig.CAMPUS_ZONE).toInstant());
    }

    /** The arrival deadline of the Allocation's approved or pending late check-in, if any (prevents auto-close while pending Manager decision). */
    Optional<LocalDate> lateArrival(long allocationId) {
        return jdbc.sql("""
                SELECT max(coalesce(deadline, requested_for)) FROM asg_late_check_in
                WHERE allocation_id = :a AND status IN ('APPROVED', 'PENDING')
                """).param("a", allocationId).query((rs, i) -> rs.getObject(1, LocalDate.class)).optional()
                .flatMap(Optional::ofNullable);
    }

    /** The arrival deadline of the Allocation's approved late check-in only. */
    Optional<LocalDate> approvedLateArrival(long allocationId) {
        return jdbc.sql("""
                SELECT max(deadline) FROM asg_late_check_in WHERE allocation_id = :a AND status = 'APPROVED'
                """).param("a", allocationId).query((rs, i) -> rs.getObject(1, LocalDate.class)).optional()
                .flatMap(Optional::ofNullable);
    }

    /** Compares the student's answers with the baseline and stores the result. */
    /**
     * The first check-in day, when the student checks in later than the allowed late check-in timeline (checkInEnd +
     * late_check_in.max_days), was approved past it, or arrives after checkInEnd without an approval; empty otherwise.
     * Only for Beds given before the check-in window ended: a Bed given during the Term is never charged backwards.
     */
    Optional<LocalDate> lateFirstDay(Alloc a, Instant at) {
        var term = terms.findPublished(a.termId()).orElse(null);
        if (term == null || term.checkInEnd() == null) {
            return Optional.empty();
        }
        Instant allocatedAt = jdbc.sql("SELECT allocated_at FROM asg_allocation WHERE id = :id").param("id", a.id())
                .query((rs, i) -> instant(rs, "allocated_at")).optional().orElse(null);
        if (allocatedAt != null && LocalDate.ofInstant(allocatedAt, TimeConfig.CAMPUS_ZONE).isAfter(term.checkInEnd())) {
            return Optional.empty();
        }
        LocalDate maxAllowed = term.checkInEnd()
                .plusDays(Math.max(0, parameters.intValue("late_check_in.max_days")));
        LocalDate day = LocalDate.ofInstant(at, TimeConfig.CAMPUS_ZONE);
        Optional<LocalDate> approved = approvedLateArrival(a.id());
        boolean beyond = day.isAfter(maxAllowed) || approved.map(d -> d.isAfter(maxAllowed)).orElse(false)
                || day.isAfter(term.checkInEnd()) && approved.isEmpty();
        return beyond ? Optional.ofNullable(term.checkInStart() != null ? term.checkInStart() : term.stayStart())
                : Optional.empty();
    }

    /**
     * Whether this inventory takes the Room's meters from report 1 (user decision 01/12/2026): the student past the
     * late check-in timeline records the furniture only and never sees the readings; Staff and Managers do.
     */
    boolean metersFromReportOne(Row h, Alloc a, Instant now) {
        return h.baselineElectricity() != null && h.baselineWater() != null
                && lateFirstDay(a, h.submittedAt() != null ? h.submittedAt() : now).isPresent();
    }

    HandoverComparison.Result compare(Row h, Alloc a) {
        List<HandoverComparison.Item> items = new ArrayList<>();
        Map<Long, Inventory.FurnitureLine> lines = new HashMap<>();
        inventory.furnitureLines(h.roomId()).forEach(l -> lines.put(l.id(), l));
        List<ItemRow> rows = items(h.id());
        inventory.furnitureItems(rows.stream().map(ItemRow::itemId).filter(i -> !lines.containsKey(i)).toList())
                .forEach(l -> lines.put(l.id(), l));
        for (ItemRow i : rows) {
            Inventory.FurnitureLine line = lines.get(i.itemId());
            items.add(new HandoverComparison.Item(i.itemId(),
                    line == null ? "Item " + i.itemId() : line.type() + " " + line.assetCode(), i.condition(),
                    // Report 2 against the record as it stood when the student filed (repaired before → Good).
                    i.recordAt(h.submittedAt())));
        }
        // The Room may stay empty for days between the inspection and the first arrival: only the hours someone lived
        // there can have used the meters, so the limit counts person-hours since each resident's arrival.
        long hours = personHours(h.roomId(), h.baselineAt(), Instant.now(clock));
        int residents = 1;
        HandoverComparison.Limits limits = new HandoverComparison.Limits(
                parameters.decimalValue("handover.electricity_tolerance"),
                parameters.decimalValue("handover.electricity_per_person_hour"),
                parameters.decimalValue("handover.water_tolerance"),
                parameters.decimalValue("handover.water_per_person_hour"),
                parameters.intValue("handover.major_mismatches"),
                parameters.decimalValue("handover.electricity_below_tolerance"),
                parameters.decimalValue("handover.water_below_tolerance"));
        HandoverComparison.Result result = HandoverComparison.compare(items, h.electricity(), h.baselineElectricity(),
                h.water(), h.baselineWater(), hours, residents, limits);
        String note = String.join("\n", result.notes());
        jdbc.sql("UPDATE asg_handover SET comparison = :c, comparison_note = :n, version = version + 1 WHERE id = :id")
                .param("c", result.level()).param("n", note.isEmpty() ? null : note.length() > 500 ? note.substring(0, 500)
                        : note)
                .param("id", h.id()).update();
        return result;
    }

    /**
     * The hours each resident of the Room lived there since the baseline reading, added up (a resident counts from
     * the later of their arrival and the reading). Without a baseline time: 0.
     */
    long personHours(long roomId, Instant baselineAt, Instant now) {
        if (baselineAt == null) {
            return 0;
        }
        List<Long> beds = inventory.bedsOfRoom(roomId).stream().map(Inventory.BedSlot::bedId).toList();
        if (beds.isEmpty()) {
            return 0;
        }
        List<Instant> arrivals = jdbc.sql("""
                SELECT resident_at FROM asg_allocation
                WHERE bed_id IN (:beds) AND status = 'ACTIVE' AND resident_at IS NOT NULL
                """).param("beds", beds).query((rs, i) -> rs.getTimestamp(1).toInstant()).list();
        long total = 0;
        for (Instant arrival : arrivals) {
            Instant from = arrival.isAfter(baselineAt) ? arrival : baselineAt;
            total += Math.max(0, Duration.between(from, now).toHours());
        }
        return total;
    }

    /**
     * Makes the inventory final: each item's final condition is kept (Damaged or Missing ones are recorded as there
     * before the student, and, when verified in the Room, a new damage opens a request), the meters cut the Room's Utility and the student pays
     * Utility from then, and the desk check-in is recorded if it was not.
     *
     * @param source {@code STUDENT} (confirmed as filed), {@code VERIFIED} (checked in the Room) or {@code AUTO}
     * @param by     the Staff member, the student who agreed, or null for the system
     */
    void finalize(Row h, Alloc a, String source, Long by, Instant now) {
        String sourceTag = "check-in inventory " + code(h.id());
        long reporter = by != null ? by : a.studentId();
        List<ItemRow> items = items(h.id());
        // Only report 3 (Staff and the student checked the Room together) opens Maintenance Requests: report 2 alone
        // (accepted as filed) and the automatic finalization are the student's word, not verified, so they open none
        // (user decision 03/12/2026). An item report 1 already has a request for keeps that request
        // (FurnitureFoundListener): no second code is opened.
        boolean verified = source.equals("VERIFIED");
        // The Staff member who checked the Room takes the requests at once (user decision 03/12/2026).
        Long assignee = verified ? staffOf(by) : null;
        for (ItemRow i : items) {
            String condition = i.finalCondition();
            boolean found = condition != null && (condition.equals("DAMAGED") || condition.equals("MISSING"));
            boolean needsRepair = found || "WORN".equals(condition);
            jdbc.sql("""
                    UPDATE asg_handover_item SET pre_existing = :pre WHERE handover_id = :h AND furniture_item_id = :item
                    """).param("pre", found).param("h", h.id()).param("item", i.itemId()).update();
            if (needsRepair && verified) {
                events.publishEvent(new FurnitureFoundDamaged(h.roomId(), i.itemId(), condition,
                        i.verifiedNote() != null ? i.verifiedNote() : i.note(), reporter, sourceTag, false, assignee));
            }
        }
        if (verified) {
            recordRepairItems(h.roomId(), items.stream().filter(i -> {
                String c = i.finalCondition();
                return "DAMAGED".equals(c) || "MISSING".equals(c) || "WORN".equals(c);
            }).toList(), reporter, sourceTag, assignee);
        }
        BigDecimal electricity = source.equals("VERIFIED") && h.verifiedElectricity() != null ? h.verifiedElectricity()
                : source.equals("AUTO") ? h.baselineElectricity() : h.electricity();
        BigDecimal water = source.equals("VERIFIED") && h.verifiedWater() != null ? h.verifiedWater()
                : source.equals("AUTO") ? h.baselineWater() : h.water();
        Instant readAt = switch (source) {
            case "VERIFIED" -> h.verifiedAt() != null ? h.verifiedAt() : now;
            case "STUDENT" -> h.submittedAt() != null ? h.submittedAt() : now;
            // AUTO: Utility counts from the code's release (check-in open, or a later payment), and an approved late
            // arrival is not charged before its arrival day (owner decision 25/11/2026).
            default -> {
                Instant released = a.codeReleasedAt() != null ? a.codeReleasedAt() : h.openedAt();
                Instant arrival = approvedLateArrival(a.id()).map(d -> d.atStartOfDay(TimeConfig.CAMPUS_ZONE).toInstant())
                        .orElse(null);
                yield arrival != null && arrival.isAfter(released) ? arrival : released;
            }
        };
        // Later than the allowed late check-in timeline: Utility counts from the first day of the check-in window and
        // the meters are report 1's, so the dormitory and the roommates are not penalized (lateFirstDay).
        Optional<LocalDate> firstDay = lateFirstDay(a, readAt);
        if (firstDay.isPresent()) {
            Instant firstCheckInInstant = firstDay.get().atStartOfDay(TimeConfig.CAMPUS_ZONE).toInstant();
            if (firstCheckInInstant.isBefore(readAt)) {
                readAt = firstCheckInInstant;
            }
            if (h.baselineElectricity() != null && h.baselineWater() != null) {
                electricity = h.baselineElectricity();
                water = h.baselineWater();
            }
        }
        // The Final report is never blank: a meter nobody read (the student's form had none, nor the Room visit)
        // keeps report 1's reading.
        if (electricity == null) {
            electricity = h.baselineElectricity();
        }
        if (water == null) {
            water = h.baselineWater();
        }
        Inventory.BedSlot bed = inventory.beds(a.termId(), List.of(a.bedId())).get(a.bedId());
        // A later reading of the Room that is higher (someone else's cut, or within the accepted misreading) stays the
        // one the split uses. Checked before: a refusal caught here would still roll the whole check-in back.
        BigDecimal cutElectricity = electricity;
        BigDecimal cutWater = water;
        if (electricity != null && water != null && bed != null && billing.lastReading(h.roomId())
                .map(last -> cutElectricity.compareTo(last.electricity()) >= 0 && cutWater.compareTo(last.water()) >= 0)
                .orElse(true)) {
            billing.recordMeterCutOn(h.roomId(), bed.roomCode(), LocalDate.ofInstant(readAt, TimeConfig.CAMPUS_ZONE),
                    electricity, water, "CHECK_IN", a.id(), by != null ? by : a.studentId());
            jdbc.sql("""
                    UPDATE bil_meter_cut SET created_at = :at
                    WHERE allocation_id = :id AND reason = 'CHECK_IN'
                    """).param("at", Timestamp.from(readAt)).param("id", a.id()).update();
        }
        jdbc.sql("""
                UPDATE asg_handover SET status = 'FINAL', source = :source, finalized_at = :now, finalized_by = :by,
                       utility_from = :from, version = version + 1
                WHERE id = :id
                """).param("source", source).param("now", Timestamp.from(now)).param("by", by)
                .param("from", Timestamp.from(readAt)).param("id", h.id()).update();
        jdbc.sql("""
                UPDATE asg_allocation SET utility_from = :from, checked_in_at = coalesce(checked_in_at, :now),
                       checked_in_by = coalesce(checked_in_by, :by), version = version + 1
                WHERE id = :id
                """).param("from", Timestamp.from(readAt)).param("now", Timestamp.from(now))
                .param("by", by != null && by != a.studentId() ? by : null).param("id", a.id()).update();
        String label = code(h.id()) + (bed == null ? "" : " · Room " + bed.roomCode());
        if (by == null) {
            audit.record(Actor.SYSTEM, "CHECK_IN_INVENTORY_FINAL", AuditLog.Tone.SUCCESS, "Check-in inventory", h.id(),
                    label, Map.of("source", source));
        } else {
            audit.record("CHECK_IN_INVENTORY_FINAL", AuditLog.Tone.SUCCESS, "Check-in inventory", h.id(), label,
                    Map.of("source", source));
        }
        events.publishEvent(new CheckInInventoryFinal(a.studentId(), bed == null ? "" : bed.roomCode(), readAt));
    }

    /**
     * Publishes {@link FurnitureFoundDamaged} for any verified items that are Damaged, Missing or Worn so a
     * Maintenance Request is created immediately when Staff record what they found in the Room (even before
     * finalization), or when the inventory is finalized. Duplicate calls are idempotent because
     * {@code FurnitureFoundListener} skips items that already have an open Maintenance Request.
     */
    void recordRepairItems(long roomId, List<ItemRow> items, long reporterId, String sourceTag, Long assignee) {
        for (ItemRow i : items) {
            String condition = i.verified() != null ? i.verified() : i.finalCondition();
            if ("DAMAGED".equals(condition) || "MISSING".equals(condition) || "WORN".equals(condition)) {
                events.publishEvent(new FurnitureFoundDamaged(roomId, i.itemId(), condition,
                        i.verifiedNote() != null ? i.verifiedNote() : i.note(), reporterId, sourceTag, false, assignee));
            }
        }
    }

    /** {@code userId} when it is a Staff member (who takes a request they found in the Room), else null. */
    Long staffOf(Long userId) {
        if (userId == null) {
            return null;
        }
        return jdbc.sql("SELECT role = 'STAFF' FROM auth_user WHERE id = :id").param("id", userId)
                .query(Boolean.class).optional().filter(Boolean::booleanValue).map(b -> userId).orElse(null);
    }

    static String code(long id) {
        return "HO-" + String.format("%06d", id);
    }

    static Optional<Long> parseCode(String id) {
        String value = id == null ? "" : id.trim().toUpperCase().replaceFirst("^HO-", "");
        if (value.isEmpty() || value.length() > 18 || !value.chars().allMatch(Character::isDigit)) {
            return Optional.empty();
        }
        return Optional.of(Long.parseLong(value));
    }

    private static Row row(ResultSet rs) throws SQLException {
        return new Row(rs.getLong("id"), rs.getLong("allocation_id"), rs.getLong("room_id"), rs.getString("status"),
                rs.getString("source"), instant(rs, "opened_at"), instant(rs, "due_at"), instant(rs, "submitted_at"),
                rs.getBigDecimal("electricity"), rs.getBigDecimal("water"), rs.getBigDecimal("baseline_electricity"),
                rs.getBigDecimal("baseline_water"), instant(rs, "baseline_at"), rs.getString("comparison"),
                rs.getString("comparison_note"), instant(rs, "verify_requested_at"), instant(rs, "visit_at"),
                instant(rs, "verified_at"), rs.getBigDecimal("verified_electricity"), rs.getBigDecimal("verified_water"),
                rs.getString("student_comment"), rs.getString("confirm_reason"), instant(rs, "finalized_at"),
                rs.getObject("finalized_by", Long.class), instant(rs, "utility_from"), rs.getString("cancelled_reason"),
                rs.getString("late_note"), instant(rs, "late_submitted_at"), rs.getInt("reminders_sent"));
    }

    private static Alloc alloc(ResultSet rs) throws SQLException {
        return new Alloc(rs.getLong("id"), rs.getLong("term_id"), rs.getLong("student_id"), rs.getLong("bed_id"),
                rs.getString("renewal"), instant(rs, "code_released_at"), instant(rs, "resident_at"),
                instant(rs, "checked_in_at"), rs.getBoolean("handover_needed"), instant(rs, "eligible_at"));
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
