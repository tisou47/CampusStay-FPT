package vn.fpt.campusstay.service.assignment;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.service.inventory.Inventory;

/**
 * Furniture charges at check-out. The student answers only for what got worse while they lived there:
 * <ul>
 * <li>a personal item (of their Bed): its condition at check-out, or the worst an inspection recorded during the stay,
 * against its condition in their final check-in inventory (without one: Good). Charge = the price of one new item of
 * its type × (share lost in the condition now − share lost in the condition at check-in), never below 0. An item
 * recorded as there before the student is never charged;</li>
 * <li>a shared item: damage Staff record at the check-out, priced as for a personal item and split evenly among the Room's residents (the leaver and the roommates
 * still living there): the leaver's line carries their share (with the rounding remainder), each roommate is invoiced
 * theirs when the check-out is completed ({@link CheckOutFurnitureService#chargeRoommates}). Otherwise the dorm
 * bears it.</li>
 * </ul>
 * Prices and shares come from Admin › Furniture types (INV's {@code furniturePrices}, {@code conditionLoss}). The
 * student is not asked to agree: the charges are settled when Staff confirm the check-out.
 */
@Component
class CheckOutCharges {

    /**
     * A line of the check-out.
     *
     * @param start     the condition at check-in (null: no inventory, counted as Good)
     * @param now       the condition at check-out (Staff's answer, or the worst during the stay when worse)
     * @param source    {@code PERSONAL} (charged to the student) or {@code NONE} (shared item not charged)
     * @param sharedWith the residents a shared item's damage is split among (1: not split)
     * @param fullAmount the whole charge before the split (equals {@code amount} when not split)
     */
    record Line(long itemId, String assetCode, String type, String typeVi, String bed, boolean personal, String start,
            String now, boolean preExisting, long unitPrice, int percent, long amount, String source, String note,
            int sharedWith, long fullAmount) {
    }

    /** The leaver's share of a charge split among {@code residents}: an even part plus the rounding remainder. */
    static long leaverShare(long full, int residents) {
        return residents <= 1 ? full : full - (residents - 1) * (full / residents);
    }

    /** A roommate's share of a charge split among {@code residents}. */
    static long roommateShare(long full, int residents) {
        return residents <= 1 ? 0 : full / residents;
    }

    /**
     * Everyone else who held a Bed in the Room in the Term by {@code at} (the check-out), one Allocation per student:
     * residents still there, and those who left before, checked out early or were terminated (spec 2026-12-06 R7).
     * People who moved in later are never charged for damage they did not live with (BE-ASG-03).
     */
    List<Long> termOccupants(long allocationId, long termId, long roomId) {
        return termOccupants(allocationId, termId, roomId, Instant.now(clock));
    }

    List<Long> termOccupants(long allocationId, long termId, long roomId, Instant at) {
        List<Long> beds = inventory.bedsOfRoom(roomId).stream().map(Inventory.BedSlot::bedId).toList();
        if (beds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT DISTINCT ON (o.student_id) o.id FROM asg_allocation o
                JOIN asg_allocation me ON me.id = :a
                WHERE o.term_id = :term AND o.status IN ('ACTIVE', 'ENDED') AND o.bed_id IN (:beds) AND o.id <> me.id
                  AND o.student_id <> me.student_id AND o.resident_at IS NOT NULL AND o.resident_at <= :at
                ORDER BY o.student_id, o.id DESC
                """).param("term", termId).param("beds", beds).param("a", allocationId)
                .param("at", java.sql.Timestamp.from(at)).query(Long.class).list();
    }

    private final JdbcClient jdbc;
    private final Inventory inventory;
    private final InspectionRecords inspections;
    private final java.time.Clock clock;

    CheckOutCharges(JdbcClient jdbc, Inventory inventory, InspectionRecords inspections, java.time.Clock clock) {
        this.jdbc = jdbc;
        this.inventory = inventory;
        this.inspections = inspections;
        this.clock = clock;
    }

    /** The percent of the price a condition costs (Admin › Furniture types › condition levels). */
    int percent(String condition) {
        return condition == null ? 0 : inventory.conditionLoss().getOrDefault(condition, 0);
    }

    /**
     * The lines of the student's check-out.
     *
     * @param answers item id → the condition Staff found at check-out (items not answered: as at check-in)
     * @param residentAt when the student started living in the Room (inspections since then count)
     */
    List<Line> lines(long allocationId, long termId, long roomId, long bedId, Instant residentAt,
            Map<Long, String> answers) {
        Map<Long, String> start = new HashMap<>();
        Map<Long, Boolean> pre = new HashMap<>();
        jdbc.sql("""
                SELECT i.furniture_item_id, coalesce(i.verified_condition, i.condition, i.baseline_condition) AS c,
                       i.pre_existing
                FROM asg_handover_item i JOIN asg_handover h ON h.id = i.handover_id
                WHERE h.allocation_id = :a AND h.status = 'FINAL'
                """).param("a", allocationId).query((rs, i) -> {
                    start.put(rs.getLong("furniture_item_id"), rs.getString("c"));
                    pre.put(rs.getLong("furniture_item_id"), rs.getBoolean("pre_existing"));
                    return null;
                }).list();
        Map<Long, String> worst = residentAt == null ? Map.of() : inspections.worstSince(roomId, residentAt);
        // Shared damage another check-out of this Room already recorded during this stay is not charged again
        // (BE-ASG-12), unless the item was repaired since (INV puts it back to Good).
        Map<Long, String> recorded = new HashMap<>();
        if (residentAt != null) {
            jdbc.sql("""
                    SELECT d.furniture_item_id, d.condition FROM asg_check_out_damage d
                    JOIN asg_check_out c ON c.id = d.check_out_id
                    WHERE c.status = 'COMPLETED' AND c.allocation_id <> :a AND c.completed_at >= :since
                      AND d.condition IS NOT NULL
                    """).param("a", allocationId).param("since", java.sql.Timestamp.from(residentAt))
                    .query((rs, i) -> {
                        recorded.merge(rs.getLong(1), rs.getString(2), (x, y) -> percent(x) >= percent(y) ? x : y);
                        return null;
                    }).list();
            jdbc.sql("""
                    SELECT furniture_item_id, condition FROM asg_item_charge WHERE created_at >= :since
                    """).param("since", java.sql.Timestamp.from(residentAt)).query((rs, i) -> {
                        recorded.merge(rs.getLong(1), rs.getString(2), (x, y) -> percent(x) >= percent(y) ? x : y);
                        return null;
                    }).list();
        }
        Map<Long, Long> prices = inventory.furniturePrices();
        int residents = termOccupants(allocationId, termId, roomId, Instant.now(clock)).size() + 1;
        List<Line> lines = new ArrayList<>();
        for (Inventory.FurnitureLine f : inventory.furnitureLines(roomId)) {
            boolean personal = f.personal() && f.bedId() != null;
            if (personal && f.bedId() != bedId) {
                continue;
            }
            long price = prices.getOrDefault(f.typeId(), 0L);
            String at = start.get(f.id());
            String found = answers.getOrDefault(f.id(), at == null ? "GOOD" : at);
            if (personal) {
                String during = worst.get(f.id());
                if (during != null && percent(during) > percent(found)) {
                    found = during;
                }
                boolean before = pre.getOrDefault(f.id(), false);
                String charged = "GOOD".equals(f.condition()) ? null : recorded.get(f.id());
                if (charged != null && percent(charged) > percent(at == null ? "GOOD" : at)) {
                    at = charged;
                }
                int pct = before ? 0 : Math.max(0, percent(found) - percent(at == null ? "GOOD" : at));
                lines.add(new Line(f.id(), f.assetCode(), f.type(), f.typeVi(), f.bedLabel(), true, at, found, before,
                        price, pct, price * pct / 100, "PERSONAL", null, 1, price * pct / 100));
            } else {
                String already = "GOOD".equals(f.condition()) ? null : recorded.get(f.id());
                if (already != null && percent(already) > percent(at == null ? "GOOD" : at)) {
                    at = already;
                }
                boolean staffRecorded = answers.containsKey(f.id())
                        && percent(found) > percent(at == null ? "GOOD" : at);
                if (staffRecorded) {
                    boolean before = pre.getOrDefault(f.id(), false);
                    int pct = before ? 0 : Math.max(0, percent(found) - percent(at == null ? "GOOD" : at));
                    long full = price * pct / 100;
                    int split = full > 0 ? residents : 1;
                    lines.add(new Line(f.id(), f.assetCode(), f.type(), f.typeVi(), null, false, at, found, before,
                            price, pct, leaverShare(full, split), "PERSONAL",
                            split > 1 ? "Shared item: split among " + split + " residents" : null, split, full));
                } else {
                    lines.add(new Line(f.id(), f.assetCode(), f.type(), f.typeVi(), null, false, at, found,
                            pre.getOrDefault(f.id(), false), price, 0, 0, "NONE", null, 1, 0));
                }
            }
        }
        return lines;
    }
}
