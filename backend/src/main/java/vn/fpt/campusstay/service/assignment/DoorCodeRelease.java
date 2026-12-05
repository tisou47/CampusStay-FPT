package vn.fpt.campusstay.service.assignment;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.common.audit.Actor;
import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.dto.setting.TermSummary;
import vn.fpt.campusstay.event.CheckInAvailable;
import vn.fpt.campusstay.event.DoorCodeActivated;
import vn.fpt.campusstay.event.DoorCodeReleased;
import vn.fpt.campusstay.event.PaymentConfirmed;
import vn.fpt.campusstay.event.ResidentLeftRoom;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.service.setting.Parameters;
import vn.fpt.campusstay.service.setting.TermCatalog;

/**
 * Releases a Room's door code to its paid residents (ADR-23, spec §6.8): (a) the Balance or the next-Term fee is
 * paid, (b) the Term's check-in start has come, (c) the Room's code is confirmed on the lock and no change is waiting
 * because someone left. The release makes the student a resident (orange on the room map) and Utility counts from
 * then (spec §6.14); the desk check-in only records the hand-over. A first release starts the student's Stay; the
 * release of a next-Term Allocation ends the Allocation of the Term before (turnover, spec §5.1 M9). It runs when a
 * Balance or next-Term fee is paid, when Staff confirm a Room's code and every 15 minutes (the check-in start). A
 * terminated student past the move-out date is never released a code. A new resident who must file a check-in
 * inventory receives the code the same way (user decision 25/11/2026): the inventory opens with it, so the student
 * enters and files report 1 without a start step.
 */
@Component
public class DoorCodeRelease {

    private record Waiting(long id, long termId, long studentId, long bedId, String renewal, boolean feePaid,
            Long previousBedId, boolean eligible) {
    }

    private final JdbcClient jdbc;
    private final JdbcStays stays;
    private final Billing billing;
    private final Inventory inventory;
    private final TermCatalog terms;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;
    private final Clock clock;
    private final Parameters parameters;
    private final HandoverCore handovers;

    DoorCodeRelease(JdbcClient jdbc, JdbcStays stays, Billing billing, Inventory inventory, TermCatalog terms,
            ApplicationEventPublisher events, AuditLog audit, Clock clock, Parameters parameters,
            HandoverCore handovers) {
        this.handovers = handovers;
        this.parameters = parameters;
        this.jdbc = jdbc;
        this.stays = stays;
        this.billing = billing;
        this.inventory = inventory;
        this.terms = terms;
        this.events = events;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * SQL on an Allocation {@code a}: another student still lives in its Bed and has no Bed of their own in that Term
     * (two residents who exchange Beds at the turnover do not wait for each other).
     */
    static final String BED_OCCUPIED = """
            EXISTS (SELECT 1 FROM asg_allocation o
                    WHERE o.bed_id = a.bed_id AND o.student_id <> a.student_id AND o.status = 'ACTIVE'
                      AND o.resident_at IS NOT NULL
                      AND NOT EXISTS (SELECT 1 FROM asg_allocation m WHERE m.student_id = o.student_id
                                      AND m.term_id = a.term_id AND m.status = 'ACTIVE' AND m.bed_id <> a.bed_id))
            """;

    /** The Balance was paid (same transaction as the payment). */
    @EventListener
    void on(PaymentConfirmed e) {
        if (e.type().equals("BALANCE") && e.allocationId() != null) {
            release("allocation_id_list", List.of(e.allocationId()));
        }
    }

    /** A new code was confirmed on the Room's lock: those who waited for it receive it. */
    // Same transaction: the release is part of confirming the code on the lock.
    @EventListener
    void on(DoorCodeActivated e) {
        List<Long> beds = inventory.bedsOfRoom(e.roomId()).stream().map(Inventory.BedSlot::bedId).toList();
        if (!beds.isEmpty()) {
            release("bed_list", beds);
        }
    }

    /** These Allocations, if they wait for their code (a next-Term fee was just paid; the caller's transaction). */
    void releaseAllocations(List<Long> allocationIds) {
        if (!allocationIds.isEmpty()) {
            release("allocation_id_list", allocationIds);
        }
    }

    /** Every Allocation waiting for its code (the check-in start passed since the last run). @return codes released */
    @Transactional
    public int releaseDue() {
        return release(null, List.of());
    }

    /**
     * The student starts the check-in inventory (they are at the Room): their code is released if (a)–(c) hold, even
     * though they need an inventory. Runs in the caller's transaction. @return whether the code was released
     */
    boolean releaseForInventory(long allocationId) {
        return release("allocation_id_list", List.of(allocationId), allocationId) > 0;
    }

    /**
     * An approved late check-in waits for the student: the door code and the check-in inventory open on the day they
     * asked to arrive (or the approved deadline, if earlier), unless Staff recorded that they arrived (V192).
     * {@code a} is the Allocation's alias; the query binds {@code :today} (campus date).
     */
    static final String LATE_ARRIVAL_HELD = """
            EXISTS (SELECT 1 FROM asg_late_check_in l WHERE l.allocation_id = a.id AND l.status = 'APPROVED'
                      AND l.arrived_at IS NULL
                      AND least(l.requested_for, coalesce(l.deadline, l.requested_for)) > :today)""";

    /** The day an approved late check-in opens the Allocation's door code and inventory, while it still waits. */
    Optional<LocalDate> lateArrivalHeldUntil(long allocationId) {
        LocalDate today = LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE));
        return jdbc.sql("""
                SELECT least(l.requested_for, coalesce(l.deadline, l.requested_for)) FROM asg_late_check_in l
                WHERE l.allocation_id = :id AND l.status = 'APPROVED' AND l.arrived_at IS NULL
                  AND least(l.requested_for, coalesce(l.deadline, l.requested_for)) > :today
                ORDER BY l.created_at DESC, l.id DESC LIMIT 1
                """).param("id", allocationId).param("today", today).query(LocalDate.class).optional();
    }

    /**
     * The student of an approved late check-in arrived before their day (Staff at the desk): the wait ends and the
     * code is released if everything else holds. Runs in the caller's transaction. @return codes released
     */
    int lateArrived(long allocationId, long staffId) {
        jdbc.sql("""
                UPDATE asg_late_check_in SET arrived_at = :now, arrived_by = :by, version = version + 1
                WHERE allocation_id = :id AND status = 'APPROVED' AND arrived_at IS NULL
                """).param("now", Timestamp.from(Instant.now(clock))).param("by", staffId).param("id", allocationId)
                .update();
        return release("allocation_id_list", List.of(allocationId));
    }

    /** Hours from now to the end of the Term's last check-in day (at least 1), for the "file your inventory" notice. */
    static int hoursUntilCheckInEnd(Optional<TermSummary> term, Instant now) {
        LocalDate end = term.map(TermSummary::checkInEnd).orElse(null);
        if (end == null) {
            return 1;
        }
        Instant due = end.plusDays(1).atStartOfDay(TimeConfig.CAMPUS_ZONE).toInstant();
        return (int) Math.max(1, Math.ceilDiv(java.time.Duration.between(now, due).toMinutes(), 60));
    }

    /**
     * Whether a new resident is expected to file a check-in inventory: the setting is on and they move into this Room
     * (a first Allocation, or a next-Term Allocation in another Room). Since 25/11/2026 the code no longer waits for it.
     */
    boolean needsInventory(Long previousBedId, long bedId) {
        if (!parameters.boolValue("handover.required")) {
            return false;
        }
        if (previousBedId == null) {
            return true;
        }
        Map<Long, Inventory.BedSlot> both = inventory.beds(List.of(previousBedId, bedId));
        Inventory.BedSlot before = both.get(previousBedId);
        Inventory.BedSlot now = both.get(bedId);
        return before == null || now == null || before.roomId() != now.roomId();
    }

    private int release(String by, List<Long> ids) {
        return release(by, ids, null);
    }

    /**
     * @param by     {@code allocation_id_list}, {@code bed_list} or null for every waiting Allocation
     * @param forced the Allocation whose student started the inventory: released although it needs one
     */
    private int release(String by, List<Long> ids, Long forced) {
        String filter = by == null ? "" : by.equals("bed_list") ? " AND a.bed_id IN (:ids)" : " AND a.id IN (:ids)";
        var spec = jdbc.sql("""
                SELECT a.id, a.term_id, a.student_id, a.bed_id, a.renewal, a.fee_paid_at IS NOT NULL AS fee_paid,
                       (SELECT p.bed_id FROM asg_allocation p WHERE p.id = a.previous_allocation_id) AS previous_bed,
                       a.eligible_at IS NOT NULL AS eligible
                FROM asg_allocation a
                WHERE a.status = 'ACTIVE' AND a.code_released_at IS NULL
                  AND NOT EXISTS (SELECT 1 FROM asg_termination t WHERE t.allocation_id = a.id AND t.status = 'OVERDUE')
                  AND NOT EXISTS (SELECT 1 FROM asg_late_check_in l WHERE l.allocation_id = a.id AND l.status IN ('PENDING', 'REJECTED'))
                  AND NOT """ + " " + LATE_ARRIVAL_HELD + " AND NOT (" + BED_OCCUPIED + ")" + filter
                + " ORDER BY a.id FOR UPDATE OF a SKIP LOCKED");
        spec = spec.param("today", LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE)));
        if (by != null) {
            spec = spec.param("ids", ids);
        }
        List<Waiting> waiting = spec.query((rs, i) -> new Waiting(rs.getLong("id"), rs.getLong("term_id"),
                rs.getLong("student_id"), rs.getLong("bed_id"), rs.getString("renewal"), rs.getBoolean("fee_paid"),
                rs.getObject("previous_bed", Long.class), rs.getBoolean("eligible")))
                .list().stream()
                // A next-Term Allocation waits for its next-Term fee (spec §6.8 (a)).
                .filter(w -> w.renewal() == null || w.feePaid())
                .toList();
        if (waiting.isEmpty()) {
            return 0;
        }
        LocalDate today = LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE));
        Map<Long, Optional<TermSummary>> termsById = new HashMap<>();
        List<Waiting> started = waiting.stream().filter(w -> termsById
                .computeIfAbsent(w.termId(), terms::findPublished)
                .map(t -> t.checkInStart() == null ? !today.isBefore(t.stayStart()) : !today.isBefore(t.checkInStart()))
                .orElse(false)).toList();
        if (started.isEmpty()) {
            return 0;
        }
        Map<Long, Billing.CheckInDue> unpaid = billing.checkInDues(started.stream().map(Waiting::id).toList());
        List<Waiting> paid = started.stream().filter(w -> !unpaid.containsKey(w.id())).toList();
        Map<Long, Inventory.BedSlot> beds = inventory.beds(paid.stream().map(Waiting::bedId).toList());
        Set<Long> ready = inventory.doorCodeReady(beds.values().stream().map(Inventory.BedSlot::roomId).toList());
        Instant now = Instant.now(clock);
        Map<String, List<Long>> byRoom = new LinkedHashMap<>();
        for (Waiting w : paid) {
            Inventory.BedSlot bed = beds.get(w.bedId());
            if (bed == null || !ready.contains(bed.roomId())) {
                continue;
            }
            boolean needsReport = needsInventory(w.previousBedId(), w.bedId());
            if (needsReport && !Long.valueOf(w.id()).equals(forced)) {
                // Check-in day and everything paid (user decision 25/11/2026): the new resident receives the code at
                // once and their check-in inventory (report 1) opens; they file it in the Room and Staff review it.
                jdbc.sql("""
                        UPDATE asg_allocation SET eligible_at = coalesce(eligible_at, :now), handover_needed = TRUE,
                               version = version + 1
                        WHERE id = :id
                        """).param("now", Timestamp.from(now)).param("id", w.id()).update();
            }
            if (Long.valueOf(w.id()).equals(forced)) {
                jdbc.sql("UPDATE asg_allocation SET handover_needed = TRUE, eligible_at = coalesce(eligible_at, :now) "
                        + "WHERE id = :id").param("now", Timestamp.from(now)).param("id", w.id()).update();
            }
            jdbc.sql("""
                    UPDATE asg_allocation SET code_released_at = :now, resident_at = coalesce(resident_at, :now),
                           version = version + 1
                    WHERE id = :id
                    """).param("now", Timestamp.from(now)).param("id", w.id()).update();
            audit.record(Actor.SYSTEM, "DOOR_CODE_RELEASED", AuditLog.Tone.SUCCESS, "Allocation", w.id(),
                    "Room " + bed.roomCode() + " · Bed " + bed.bedLabel(), null);
            if (w.renewal() != null) {
                endPreviousTerm(w, bed, now);
            } else {
                stays.joinStay(w.id(), now);
            }
            if (needsReport && !Long.valueOf(w.id()).equals(forced) && handovers.ofAllocation(w.id(), false).isEmpty()) {
                handovers.allocation(w.id()).ifPresent(a -> {
                    long id = handovers.open(a, bed, now);
                    events.publishEvent(new CheckInAvailable(w.studentId(), bed.roomCode(),
                            handovers.byId(id, false).orElseThrow().dueAt()));
                });
            }
            byRoom.computeIfAbsent(bed.roomCode(), r -> new ArrayList<>()).add(w.studentId());
        }
        byRoom.forEach((room, students) -> events.publishEvent(new DoorCodeReleased(room, List.copyOf(students))));
        return byRoom.values().stream().mapToInt(List::size).sum();
    }

    /**
     * A continuing resident lives in the next Term from now (spec §5.1 M9): the Allocation of the Term before ends
     * (Term end). A mover leaves the old Room, so its door code must change.
     */
    private void endPreviousTerm(Waiting w, Inventory.BedSlot bed, Instant now) {
        record Previous(long id, long bedId, boolean resident) {
        }
        List<Previous> previous = jdbc.sql("""
                UPDATE asg_allocation SET status = 'ENDED', ended_at = :now, end_reason = 'TERM_END', version = version + 1
                WHERE student_id = :s AND status = 'ACTIVE' AND term_id <> :t
                RETURNING id, bed_id, resident_at IS NOT NULL AS resident
                """).param("now", Timestamp.from(now)).param("s", w.studentId()).param("t", w.termId())
                .query((rs, i) -> new Previous(rs.getLong("id"), rs.getLong("bed_id"), rs.getBoolean("resident")))
                .list();
        Map<Long, Inventory.BedSlot> old = inventory.beds(previous.stream().map(Previous::bedId).toList());
        for (Previous p : previous) {
            Inventory.BedSlot from = old.get(p.bedId());
            if (p.resident() && from != null && from.roomId() != bed.roomId()) {
                events.publishEvent(new ResidentLeftRoom(from.roomId(), "MOVE_OUT"));
            }
        }
    }
}
