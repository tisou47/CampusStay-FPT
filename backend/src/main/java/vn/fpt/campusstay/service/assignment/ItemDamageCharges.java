package vn.fpt.campusstay.service.assignment;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.service.setting.Parameters;

/**
 * Damage found after an item's last record is charged to the people who lived with it since then (spec 2026-12-06
 * R7 "Check-in reports", Maintenance charges): a personal item to its Bed's occupants (to the Room when the Bed was
 * empty), a shared item split among the Room's occupants. Once per record ({@code asg_item_charge}).
 */
@Component
class ItemDamageCharges {

    private final JdbcClient jdbc;
    private final Inventory inventory;
    private final Billing billing;
    private final Parameters parameters;
    private final AuditLog audit;
    private final Clock clock;

    ItemDamageCharges(JdbcClient jdbc, Inventory inventory, Billing billing, Parameters parameters, AuditLog audit,
            Clock clock) {
        this.jdbc = jdbc;
        this.inventory = inventory;
        this.billing = billing;
        this.parameters = parameters;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * Charges the item's damage from {@code from} (recorded at {@code since}) to {@code to}.
     *
     * @param until         when the person who found it moved in (or now)
     * @param exceptStudent the student who found it, never charged (0: nobody)
     * @return the whole amount charged (0: nothing worse, already charged, or nobody lived there)
     */
    long charge(long roomId, long itemId, String from, Instant since, String to, Instant until, long exceptStudent,
            String source, long sourceId, String label) {
        Map<String, Integer> loss = inventory.conditionLoss();
        int percent = loss.getOrDefault(to, 0) - loss.getOrDefault(from == null ? "GOOD" : from, 0);
        Inventory.FurnitureLine item = inventory.furnitureLines(roomId).stream().filter(f -> f.id() == itemId)
                .findFirst().orElse(null);
        if (percent <= 0 || since == null || item == null) {
            return 0;
        }
        long full = inventory.furniturePrices().getOrDefault(item.typeId(), 0L) * percent / 100;
        if (full <= 0) {
            return 0;
        }
        List<Long> beds = inventory.bedsOfRoom(roomId).stream().map(Inventory.BedSlot::bedId).toList();
        List<Occupant> occupants = item.personal() && item.bedId() != null
                ? occupants(List.of(item.bedId()), since, until, exceptStudent) : List.of();
        if (occupants.isEmpty()) { // a shared item, or a personal one whose Bed was empty: the Room's (spec, my call)
            occupants = occupants(beds, since, until, exceptStudent);
        }
        java.util.Set<Long> reported = reportedAsBad(itemId, since, loss.getOrDefault(to, 0), loss);
        occupants = occupants.stream().filter(o -> !reported.contains(o.studentId())).toList();
        if (occupants.isEmpty() || jdbc.sql("""
                INSERT INTO asg_item_charge (furniture_item_id, baseline_at, condition, source, source_id, amount)
                VALUES (:item, :since, :to, :source, :sid, :amount) ON CONFLICT DO NOTHING
                """).param("item", itemId).param("since", Timestamp.from(since)).param("to", to)
                .param("source", source).param("sid", sourceId).param("amount", full).update() == 0) {
            return 0;
        }
        Map<Long, Inventory.BedSlot> slots = inventory.beds(occupants.stream().map(Occupant::bedId).toList());
        Instant due = Instant.now(clock).plus(Duration.ofDays(parameters.intValue("checkout.damage_due_days")));
        String what = item.type() + " " + item.assetCode() + " · " + to.charAt(0) + to.substring(1).toLowerCase()
                + " (" + percent + "%)";
        for (int i = 0; i < occupants.size(); i++) {
            Occupant o = occupants.get(i);
            long share = i == 0 ? CheckOutCharges.leaverShare(full, occupants.size())
                    : CheckOutCharges.roommateShare(full, occupants.size());
            Inventory.BedSlot slot = slots.get(o.bedId());
            billing.issueCharge(new Billing.ChargeRequest(o.termId(), o.studentId(), o.allocationId(),
                    slot == null ? 0 : slot.buildingId(), "DAMAGE", label + (slot == null ? "" : " · Room " + slot.roomCode()),
                    share, List.of(new Billing.ChargeLine(what + (occupants.size() > 1 ? " ÷ " + occupants.size() : ""),
                            share)),
                    due, "ITEM-" + source + "-" + sourceId + "-" + itemId + "-" + o.allocationId()));
        }
        audit.record("ITEM_DAMAGE_CHARGED", AuditLog.Tone.INFO, "Furniture item", itemId, item.assetCode(),
                Map.of("source", source, "amount", full, "occupants", occupants.size()));
        return full;
    }

    /**
     * Students whose own check-in report since the record found the item at least as bad: they found the damage,
     * they did not make it (review C1).
     */
    private java.util.Set<Long> reportedAsBad(long itemId, Instant since, int lossTo, Map<String, Integer> loss) {
        java.util.Set<Long> students = new java.util.HashSet<>();
        jdbc.sql("""
                SELECT a.student_id, coalesce(i.verified_condition, i.condition) AS c
                FROM asg_handover_item i JOIN asg_handover h ON h.id = i.handover_id
                JOIN asg_allocation a ON a.id = h.allocation_id
                WHERE i.furniture_item_id = :item AND h.status IN ('SUBMITTED', 'VERIFYING', 'FINAL')
                  AND h.opened_at >= :since AND coalesce(i.verified_condition, i.condition) IS NOT NULL
                """).param("item", itemId).param("since", Timestamp.from(since)).query((rs, i) -> {
                    if (loss.getOrDefault(rs.getString("c"), 0) >= lossTo) {
                        students.add(rs.getLong("student_id"));
                    }
                    return null;
                }).list();
        return students;
    }

    private record Occupant(long allocationId, long studentId, long termId, long bedId) {
    }

    /** Who lived on the Beds between the record and {@code until}: one Allocation per student, the latest. */
    private List<Occupant> occupants(List<Long> beds, Instant since, Instant until, long exceptStudent) {
        if (beds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT DISTINCT ON (student_id) id, student_id, term_id, bed_id FROM asg_allocation
                WHERE bed_id IN (:beds) AND status IN ('ACTIVE', 'ENDED') AND student_id <> :me
                  AND resident_at IS NOT NULL AND resident_at < :until AND (ended_at IS NULL OR ended_at > :since)
                ORDER BY student_id, id DESC
                """).param("beds", beds).param("me", exceptStudent).param("until", Timestamp.from(until))
                .param("since", Timestamp.from(since))
                .query((rs, i) -> new Occupant(rs.getLong("id"), rs.getLong("student_id"), rs.getLong("term_id"),
                        rs.getLong("bed_id")))
                .list();
    }
}
