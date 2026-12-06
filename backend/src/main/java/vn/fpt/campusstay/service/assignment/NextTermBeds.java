package vn.fpt.campusstay.service.assignment;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;

import vn.fpt.campusstay.service.inventory.Inventory;

/**
 * The Bed a resident holds for a later Term (spec 2026-12-06 "Who is who"): in the same Room they continue; in another
 * Room they are a mover and check out of the old Room.
 */
final class NextTermBeds {

    /** The later Allocation and whether it lies in the Room of the one asked about. */
    record Next(long allocationId, boolean sameRoom) {
    }

    private final JdbcClient jdbc;
    private final Inventory inventory;

    NextTermBeds(JdbcClient jdbc, Inventory inventory) {
        this.jdbc = jdbc;
        this.inventory = inventory;
    }

    /** The student's live Allocation of a later Term than {@code allocationId}'s, if any. */
    Optional<Next> of(long allocationId) {
        record Row(long id, long bed, long nextBed) {
        }
        return jdbc.sql("""
                SELECT o.id, a.bed_id, o.bed_id AS next_bed
                FROM asg_allocation a JOIN asg_allocation o ON o.student_id = a.student_id AND o.id <> a.id
                -- shortcut: a later Term has a higher id (Terms are created in order); compare start dates if that changes.
                WHERE a.id = :a AND o.status = 'ACTIVE' AND o.term_id > a.term_id
                ORDER BY o.id DESC LIMIT 1
                """).param("a", allocationId)
                .query((rs, i) -> new Row(rs.getLong("id"), rs.getLong("bed_id"), rs.getLong("next_bed")))
                .optional().map(r -> {
                    Map<Long, Inventory.BedSlot> beds = inventory.beds(List.of(r.bed(), r.nextBed()));
                    Inventory.BedSlot from = beds.get(r.bed());
                    Inventory.BedSlot to = beds.get(r.nextBed());
                    return new Next(r.id(), from != null && to != null && from.roomId() == to.roomId());
                });
    }

    /** The next-Term Allocation of a mover (another Room), if {@code allocationId}'s student is one. */
    Optional<Long> movingTo(long allocationId) {
        // A terminated student leaves for good: their next-Term Bed is cancelled at check-out, never moved to.
        boolean terminated = jdbc.sql("""
                SELECT count(*) FROM asg_termination WHERE allocation_id = :a AND status IN ('NOTICE_SENT', 'OVERDUE')
                """).param("a", allocationId).query(Long.class).single() > 0;
        return terminated ? Optional.empty() : of(allocationId).filter(n -> !n.sameRoom()).map(Next::allocationId);
    }
}
