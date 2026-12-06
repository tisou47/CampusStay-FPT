package vn.fpt.campusstay.service.assignment;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.BlockScope;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.service.auth.UserDirectory;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.service.setting.Parameters;
import vn.fpt.campusstay.service.setting.TermCatalog;

/**
 * Staff check the students' own check-out reports (spec 2026-12-06 R5, R6): a report may be flagged until its refund
 * would be released; a flagged report holds its refund until Staff verify it, within
 * {@code checkout.verify_limit_days}.
 */
@Service
public class CheckOutVerificationService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    /** A check-out report of the Room: the reading and each item's condition ({@code furniture-<id>} → label). */
    public record Report(String allocationId, String student, Instant checkedOutAt, BigDecimal electricity,
            BigDecimal water, Map<String, String> items, boolean verified) {
    }

    /** A Room Staff should visit (R5): {@code reasons} "Everyone left", "Readings out of order", "Reports differ". */
    public record TurnoverRoom(String room, List<String> reasons, List<Report> reports) {
    }

    public record Turnover(String term, List<TurnoverRoom> items) {
    }

    public record Recorded(int corrected) {
    }

    private record Stay(long allocationId, long studentId, long bedId, String status, String endReason,
            String checkOut, Instant completedAt, BigDecimal electricity, BigDecimal water, Instant verifiedAt) {
    }

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final CheckOutChargeStore store;
    private final JdbcRefundHolds holds;
    private final CheckOutFurnitureService furniture;
    private final Billing billing;
    private final Parameters parameters;
    private final TermCatalog terms;
    private final Inventory inventory;
    private final BlockScope blockScope;
    private final UserDirectory users;
    private final AuditLog audit;
    private final Clock clock;

    CheckOutVerificationService(JdbcClient jdbc, CurrentUser currentUser, CheckOutChargeStore store,
            JdbcRefundHolds holds, CheckOutFurnitureService furniture, Billing billing, Parameters parameters,
            TermCatalog terms, Inventory inventory, BlockScope blockScope, UserDirectory users, AuditLog audit,
            Clock clock) {
        this.terms = terms;
        this.inventory = inventory;
        this.blockScope = blockScope;
        this.users = users;
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.store = store;
        this.holds = holds;
        this.furniture = furniture;
        this.billing = billing;
        this.parameters = parameters;
        this.audit = audit;
        this.clock = clock;
    }

    /** Flags a completed check-out report for verification; the student sees the note. */
    @Transactional
    public void flag(String allocationId, String note) {
        AuthenticatedUser me = currentUser.require(Permission.DESK);
        CheckOutChargeStore.Target t = store.target(allocationId, true);
        if (!"COMPLETED".equals(t.status())) {
            throw ApiException.conflict("NOT_CHECKED_OUT", "This student has not checked out yet.");
        }
        boolean flagged = jdbc.sql("SELECT flagged_at IS NOT NULL FROM asg_check_out WHERE allocation_id = :a")
                .param("a", t.allocationId()).query(Boolean.class).single();
        if (flagged) {
            throw ApiException.conflict("ALREADY_FLAGGED", "This report is already flagged.");
        }
        LocalDate today = LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE));
        holds.releaseDayUnflagged(t.allocationId()).filter(day -> !today.isBefore(day)).ifPresent(day -> {
            throw ApiException.conflict("FLAG_WINDOW_CLOSED",
                    "This report could be flagged until " + DAY.format(day.minusDays(1)) + ".");
        });
        String text = note.trim();
        jdbc.sql("""
                UPDATE asg_check_out SET flagged_at = :now, flagged_by = :by, flag_note = :note, version = version + 1
                WHERE allocation_id = :a
                """).param("now", Timestamp.from(Instant.now(clock))).param("by", me.userId()).param("note", text)
                .param("a", t.allocationId()).update();
        audit.record("CHECK_OUT_FLAGGED", AuditLog.Tone.WARNING, "Allocation", t.allocationId(),
                "Room " + t.roomCode() + " · Bed " + t.bedLabel(), Map.of("note", text));
    }

    /**
     * Staff's record replaces a flagged report (spec R6): the furniture ({@code answers}, null keeps the student's) and
     * the meter reading (null keeps it); the settlement is corrected by difference.
     */
    @Transactional
    public CheckOutFurnitureService.Charges verify(String allocationId, BigDecimal electricity, BigDecimal water,
            List<CheckOutFurnitureService.Answer> answers) {
        AuthenticatedUser me = currentUser.require(Permission.DESK);
        CheckOutChargeStore.Target t = store.target(allocationId, true);
        if (!"COMPLETED".equals(t.status())) {
            throw ApiException.conflict("NOT_CHECKED_OUT", "This student has not checked out yet.");
        }
        record Row(Instant flaggedAt, Instant verifiedAt, long damage) {
        }
        Row row = jdbc.sql("""
                SELECT flagged_at, verified_at, damage_charge FROM asg_check_out WHERE allocation_id = :a FOR UPDATE
                """).param("a", t.allocationId())
                .query((rs, i) -> new Row(HandoverCore.instant(rs, "flagged_at"), HandoverCore.instant(rs, "verified_at"),
                        rs.getLong("damage_charge")))
                .single();
        if (row.flaggedAt() == null) {
            throw ApiException.conflict("NOT_FLAGGED", "Flag the report before verifying it.");
        }
        if (row.verifiedAt() != null) {
            throw ApiException.conflict("ALREADY_VERIFIED", "This report is already verified.");
        }
        LocalDate last = LocalDate.ofInstant(row.flaggedAt(), TimeConfig.CAMPUS_ZONE)
                .plusDays(parameters.intValue("checkout.verify_limit_days"));
        if (LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE)).isAfter(last)) {
            throw ApiException.conflict("VERIFY_LIMIT_PASSED",
                    "The verification limit passed on " + DAY.format(last) + ": the student's report stands.");
        }
        long damage = answers == null ? row.damage()
                : furniture.writeLines(t, answers, electricity, water, me.userId());
        Billing.Correction c = billing.correctCheckOut(new Billing.SettlementRequest(t.termId(), t.studentId(),
                t.allocationId(), JdbcStays.allocationsOfStay(jdbc, t.allocationId()), t.roomId(), t.roomCode(),
                t.buildingId(), electricity, water, damage - row.damage(), mover(t.allocationId())), me.userId());
        jdbc.sql("""
                UPDATE asg_check_out SET verified_at = :now, verified_by = :by, utility_share = :share,
                       electricity = coalesce(:e, electricity), water = coalesce(:w, water), version = version + 1
                WHERE allocation_id = :a
                """).param("now", Timestamp.from(Instant.now(clock))).param("by", me.userId())
                .param("share", c.shareAfter()).param("e", electricity).param("w", water)
                .param("a", t.allocationId()).update();
        audit.record("CHECK_OUT_VERIFIED", AuditLog.Tone.INFO, "Allocation", t.allocationId(),
                "Room " + t.roomCode() + " · Bed " + t.bedLabel(), Map.of("difference", c.difference()));
        return store.charges(t);
    }

    /** The Term whose residents leave now: the one before the latest next Term whose fees are due (the window open). */
    private Optional<TermCatalog.Renewal> turnoverTerm() {
        Instant now = Instant.now(clock);
        return terms.renewals().stream().filter(r -> r.feesDueAt() != null && !r.feesDueAt().isAfter(now)).findFirst();
    }

    /** The Rooms of the Block Staff should visit at this turnover (spec R5), each with its reports side by side. */
    @Transactional(readOnly = true)
    public Turnover turnover(String block) {
        currentUser.require(Permission.DESK);
        long buildingId = building(block);
        Optional<TermCatalog.Renewal> renewal = turnoverTerm();
        if (renewal.isEmpty()) {
            return new Turnover(null, List.of());
        }
        long term = renewal.get().previousTermId();
        Map<Long, Inventory.BedSlot> beds = inventory.bedsOfBuilding(buildingId).stream()
                .collect(Collectors.toMap(Inventory.BedSlot::bedId, b -> b));
        Map<Long, List<Stay>> byRoom = new TreeMap<>();
        for (Stay s : stays(term, beds.keySet())) {
            byRoom.computeIfAbsent(beds.get(s.bedId()).roomId(), k -> new ArrayList<>()).add(s);
        }
        List<Long> recorded = jdbc.sql("SELECT room_id FROM asg_room_record WHERE term_id = :t").param("t", term)
                .query(Long.class).list();
        Map<Long, String> roomCodes = beds.values().stream()
                .collect(Collectors.toMap(Inventory.BedSlot::roomId, Inventory.BedSlot::roomCode, (a, b) -> a));
        List<TurnoverRoom> items = new ArrayList<>();
        for (Map.Entry<Long, List<Stay>> e : byRoom.entrySet()) {
            if (recorded.contains(e.getKey())) {
                continue;
            }
            List<Stay> stays = e.getValue();
            List<Stay> done = stays.stream().filter(s -> "COMPLETED".equals(s.checkOut()))
                    .sorted(java.util.Comparator.comparing(Stay::completedAt)).toList();
            Map<Long, Map<Long, String>> conditions = conditions(done.stream().map(Stay::allocationId).toList());
            List<String> reasons = new ArrayList<>();
            if (stays.stream().allMatch(s -> "CHECK_OUT".equals(s.endReason()) || "NO_CHECK_OUT".equals(s.endReason()))) {
                reasons.add("Everyone left");
            }
            for (int i = 1; i < done.size(); i++) {
                Stay a = done.get(i - 1);
                Stay b = done.get(i);
                if (b.electricity().compareTo(a.electricity()) < 0 || b.water().compareTo(a.water()) < 0) {
                    reasons.add("Readings out of order");
                    break;
                }
            }
            Map<Long, java.util.Set<String>> seen = new java.util.HashMap<>();
            conditions.values().forEach(m -> m.forEach((item, c) -> seen.computeIfAbsent(item, k -> new java.util.HashSet<>()).add(c)));
            if (seen.values().stream().anyMatch(v -> v.size() > 1)) {
                reasons.add("Reports differ");
            }
            if (reasons.isEmpty()) {
                continue;
            }
            Map<Long, String> names = users.displayNames(done.stream().map(Stay::studentId).toList());
            items.add(new TurnoverRoom(roomCodes.get(e.getKey()), reasons, done.stream().map(s -> {
                Map<String, String> answers = new LinkedHashMap<>();
                conditions.getOrDefault(s.allocationId(), Map.of())
                        .forEach((item, c) -> answers.put("furniture-" + item, StudentHandoverService.label(c)));
                return new Report(String.valueOf(s.allocationId()), names.get(s.studentId()), s.completedAt(),
                        s.electricity(), s.water(), answers, s.verifiedAt() != null);
            }).toList()));
        }
        return new Turnover(renewal.get().previousName(), items);
    }

    /**
     * Staff's record of a Room's furniture at the turnover (spec R5): every report of the Room it contradicts is
     * verified with it (its other items kept) and corrected by difference; the Room leaves the turnover list.
     */
    @Transactional
    public Recorded recordRoom(String block, String roomCode, List<CheckOutFurnitureService.Answer> answers) {
        AuthenticatedUser me = currentUser.require(Permission.DESK);
        if (answers.stream().anyMatch(a -> a == null || a.itemId() == null || a.condition() == null
                || a.condition().isBlank())) {
            throw FieldErrors.single("items", "Choose the condition of every item.");
        }
        long buildingId = building(block);
        long term = turnoverTerm().orElseThrow(() -> ApiException.conflict("NO_TURNOVER",
                "No Term is leaving now: the check-out window is not open.")).previousTermId();
        Map<Long, Inventory.BedSlot> beds = inventory.bedsOfBuilding(buildingId).stream()
                .filter(b -> b.roomCode().equalsIgnoreCase(roomCode.trim()))
                .collect(Collectors.toMap(Inventory.BedSlot::bedId, b -> b));
        if (beds.isEmpty()) {
            throw ApiException.notFound("This Room does not exist.");
        }
        long roomId = beds.values().iterator().next().roomId();
        Map<Long, String> staff = new java.util.HashMap<>();
        for (CheckOutFurnitureService.Answer a : answers) {
            staff.put(StudentHandoverService.parseItem(a.itemId()), StudentHandoverService.condition(a.condition()));
        }
        int n = jdbc.sql("""
                INSERT INTO asg_room_record (room_id, term_id, recorded_by) VALUES (:r, :t, :by)
                ON CONFLICT (room_id, term_id) DO NOTHING
                """).param("r", roomId).param("t", term).param("by", me.userId()).update();
        if (n == 0) {
            throw ApiException.conflict("ROOM_ALREADY_RECORDED", "Staff already recorded this Room.");
        }
        int corrected = 0;
        for (Stay s : stays(term, beds.keySet())) {
            if (!"COMPLETED".equals(s.checkOut()) || s.verifiedAt() != null) {
                continue;
            }
            record Locked(long id, Instant flaggedAt, Instant verifiedAt) {
            }
            Locked locked = jdbc.sql("""
                    SELECT id, flagged_at, verified_at FROM asg_check_out WHERE allocation_id = :a FOR UPDATE
                    """).param("a", s.allocationId())
                    .query((rs, i) -> new Locked(rs.getLong("id"), HandoverCore.instant(rs, "flagged_at"),
                            HandoverCore.instant(rs, "verified_at")))
                    .single();
            // Past the report's window the student's report stands (R5: past checkInEnd; R6: past the limit).
            if (locked.verifiedAt() != null || !open(s.allocationId(), locked.flaggedAt())) {
                continue;
            }
            long checkOutId = locked.id();
            Map<Long, CheckOutChargeStore.Saved> saved = store.saved(checkOutId);
            boolean differs = saved.values().stream().anyMatch(v -> v.condition() != null
                    && staff.containsKey(v.itemId()) && !staff.get(v.itemId()).equals(v.condition()));
            if (!differs) {
                continue;
            }
            List<CheckOutFurnitureService.Answer> merged = saved.values().stream().filter(v -> v.condition() != null)
                    .map(v -> new CheckOutFurnitureService.Answer(String.valueOf(v.itemId()),
                            staff.getOrDefault(v.itemId(), v.condition()), v.note(),
                            "OVERRIDE".equals(v.source()) ? v.amount() : null, v.overrideReason()))
                    .toList();
            CheckOutChargeStore.Target t = store.targetOf(s.allocationId());
            long before = jdbc.sql("SELECT damage_charge FROM asg_check_out WHERE id = :c").param("c", checkOutId)
                    .query(Long.class).single();
            long damage = furniture.writeLines(t, merged, null, null, me.userId());
            billing.correctCheckOut(new Billing.SettlementRequest(t.termId(), t.studentId(), t.allocationId(),
                    JdbcStays.allocationsOfStay(jdbc, t.allocationId()), t.roomId(), t.roomCode(), t.buildingId(),
                    null, null, damage - before, mover(t.allocationId())), me.userId());
            Instant now = Instant.now(clock);
            jdbc.sql("""
                    UPDATE asg_check_out SET flagged_at = coalesce(flagged_at, :now), flagged_by = coalesce(flagged_by, :by),
                           flag_note = coalesce(flag_note, 'Staff''s record of the Room'), verified_at = :now,
                           verified_by = :by, version = version + 1
                    WHERE id = :c
                    """).param("now", Timestamp.from(now)).param("by", me.userId()).param("c", checkOutId).update();
            corrected++;
        }
        audit.record("ROOM_RECORDED", AuditLog.Tone.INFO, "Room", roomId, "Room " + roomCode.trim(),
                Map.of("corrected", corrected));
        return new Recorded(corrected);
    }

    /** One Block chosen (Admin and Managers may be on "All Blocks"). */
    private long building(String block) {
        vn.fpt.campusstay.security.BlockSelection selection = blockScope.resolve(block);
        if (!selection.single()) {
            throw FieldErrors.single("block", "Choose a Block.");
        }
        return selection.singleId();
    }

    /** A report Staff may still correct: before its release day, or flagged and within the verification limit. */
    private boolean open(long allocationId, Instant flaggedAt) {
        LocalDate today = LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE));
        if (flaggedAt != null) {
            return !today.isAfter(LocalDate.ofInstant(flaggedAt, TimeConfig.CAMPUS_ZONE)
                    .plusDays(parameters.intValue("checkout.verify_limit_days")));
        }
        return holds.releaseDayUnflagged(allocationId).map(today::isBefore).orElse(true);
    }

    /** A mover's check-out settled damage only (spec R4): a correction is damage only too. */
    private boolean mover(long allocationId) {
        return jdbc.sql("SELECT moved_to IS NOT NULL FROM asg_allocation WHERE id = :a").param("a", allocationId)
                .query(Boolean.class).single();
    }

    /** The Term's stays on these Beds that count at the turnover (residents who left, check out or continue). */
    private List<Stay> stays(long term, Collection<Long> bedIds) {
        if (bedIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT a.id, a.student_id, a.bed_id, a.status, a.end_reason, c.status AS check_out, c.completed_at,
                       c.electricity, c.water, c.verified_at
                FROM asg_allocation a LEFT JOIN asg_check_out c ON c.allocation_id = a.id
                WHERE a.term_id = :t AND a.bed_id IN (:beds) AND a.resident_at IS NOT NULL
                  AND (a.status = 'ACTIVE' OR a.end_reason IN ('CHECK_OUT', 'NO_CHECK_OUT', 'TERM_END'))
                ORDER BY a.id
                """).param("t", term).param("beds", List.copyOf(bedIds))
                .query((rs, i) -> new Stay(rs.getLong("id"), rs.getLong("student_id"), rs.getLong("bed_id"),
                        rs.getString("status"), rs.getString("end_reason"), rs.getString("check_out"),
                        HandoverCore.instant(rs, "completed_at"), rs.getBigDecimal("electricity"),
                        rs.getBigDecimal("water"), HandoverCore.instant(rs, "verified_at")))
                .list();
    }

    /** Each completed check-out's recorded item conditions: allocation → item → condition code. */
    private Map<Long, Map<Long, String>> conditions(List<Long> allocations) {
        Map<Long, Map<Long, String>> result = new java.util.HashMap<>();
        if (allocations.isEmpty()) {
            return result;
        }
        jdbc.sql("""
                SELECT c.allocation_id, d.furniture_item_id, d.condition FROM asg_check_out_damage d
                JOIN asg_check_out c ON c.id = d.check_out_id
                WHERE c.allocation_id IN (:a) AND d.condition IS NOT NULL
                """).param("a", allocations)
                .query((rs, i) -> new Object[] { rs.getLong(1), rs.getLong(2), rs.getString(3) }).list()
                .forEach(r -> result.computeIfAbsent((Long) r[0], k -> new java.util.HashMap<>()).put((Long) r[1],
                        (String) r[2]));
        return result;
    }
}
