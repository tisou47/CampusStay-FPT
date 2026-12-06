package vn.fpt.campusstay.service.assignment;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.service.billing.RoomStays;
import vn.fpt.campusstay.service.inventory.Inventory;

/**
 * Implements Billing's {@link RoomStays}. A stay starts when the student became a resident (the door code was
 * released, or the desk checked them in: spec §6.14), or at the move when the student changed Room later (the moved
 * Allocation keeps the original time), and ends with the Allocation.
 */
@Component
@Transactional(readOnly = true)
class JdbcRoomStays implements RoomStays {

    private final JdbcClient jdbc;
    private final Inventory inventory;

    JdbcRoomStays(JdbcClient jdbc, Inventory inventory) {
        this.jdbc = jdbc;
        this.inventory = inventory;
    }

    @Override
    public List<Stay> stays(Collection<Long> roomIds, Instant from, Instant to) {
        return query(roomIds, from, to, false);
    }

    @Override
    public List<Stay> endedWithoutCheckOut(Collection<Long> roomIds, Instant from, Instant before) {
        return query(roomIds, from, before, true);
    }

    private List<Stay> query(Collection<Long> roomIds, Instant from, Instant to, boolean endedWithoutCheckOut) {
        if (roomIds.isEmpty()) {
            return List.of();
        }
        Map<Long, Long> roomOfBed = roomIds.stream().flatMap(r -> inventory.bedsOfRoom(r).stream())
                .collect(Collectors.toMap(Inventory.BedSlot::bedId, Inventory.BedSlot::roomId, (a, b) -> a));
        if (roomOfBed.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT id, student_id, term_id, bed_id, greatest(counted, allocated_at) AS since, ended_at, end_reason, moved_to
                FROM (SELECT a.*, coalesce(a.utility_from, CASE WHEN a.handover_needed THEN NULL ELSE a.resident_at END)
                             AS counted
                      FROM asg_allocation a WHERE a.bed_id IN (:beds)) a
                -- A resident who files a check-in inventory pays Utility from its meter reading (utility_from).
                WHERE counted IS NOT NULL
                  AND (:ended AND end_reason = 'NO_CHECK_OUT' AND moved_to IS NULL AND ended_at >= :from AND ended_at < :to
                       OR NOT :ended AND greatest(counted, allocated_at) < :to
                          AND (ended_at IS NULL OR ended_at > :from))
                ORDER BY since, id
                """)
                .param("ended", endedWithoutCheckOut)
                .param("beds", List.copyOf(roomOfBed.keySet())).param("from", Timestamp.from(from))
                .param("to", Timestamp.from(to))
                .query((rs, i) -> {
                    Timestamp ended = rs.getTimestamp("ended_at");
                    // A mover (spec 2026-12-06 R4): the close bills the old Room's share like any resident's.
                    boolean moved = rs.getObject("moved_to") != null;
                    return new Stay(rs.getLong("id"), rs.getLong("student_id"), rs.getLong("term_id"),
                            roomOfBed.get(rs.getLong("bed_id")), rs.getTimestamp("since").toInstant(),
                            ended == null ? null : ended.toInstant(), !moved && "CHECK_OUT".equals(rs.getString("end_reason")),
                            !moved && "NO_CHECK_OUT".equals(rs.getString("end_reason")));
                })
                .list();
    }

    @Override
    public List<Long> allocationsOfStay(long allocationId) {
        return JdbcStays.allocationsOfStay(jdbc, allocationId);
    }
}
