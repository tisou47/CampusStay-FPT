package vn.fpt.campusstay.service.maintenance;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.event.FurnitureRepaired;
import vn.fpt.campusstay.repository.maintenance.RequestStore;

/**
 * Report 1 follows its repairs (user decisions 25/11/2026 and 02/12/2026): a furniture item an inspection found Worn,
 * Damaged or Missing is Good again in that Room's inspection once the Maintenance Request it opened is done (resolved
 * in an empty Room, confirmed by a resident in an occupied one, or closed), so the next record of the Room starts from
 * the repaired item. A check-in inventory already open keeps its own snapshot of the record and is told through
 * {@link FurnitureRepaired} (Assignment records the repair on it).
 */
@Component
class ReportOneRepairs {

    private record Found(long inspectionRoomId, String checkKey) {
    }

    private record FoundResult(long inspectionRoomId, long itemId) {
    }

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    ReportOneRepairs(JdbcClient jdbc, ApplicationEventPublisher events, Clock clock) {
        this.jdbc = jdbc;
        this.events = events;
        this.clock = clock;
    }

    /** The request is done: each furniture item or checklist item of an inspection it came from is Good/Pass again. Caller's transaction. */
    void repaired(RequestStore.Request r) {
        String repaired = "Repaired: " + r.code();
        Set<Long> items = new LinkedHashSet<>();
        if (r.furnitureItemId() != null) {
            items.add(r.furnitureItemId());
        }
        List<Found> found = jdbc.sql("""
                SELECT c.inspection_room_id, c.check_key
                FROM mnt_inspection_room_check c
                WHERE c.created_request_id = :req
                  AND (c.result = 'FAIL' OR c.condition IN ('WORN', 'DAMAGED', 'MISSING'))
                """).param("req", r.id())
                .query((rs, i) -> new Found(rs.getLong(1), rs.getString(2)))
                .list();
        for (Found f : found) {
            boolean isFurniture = f.checkKey() != null && f.checkKey().startsWith("FURNITURE:");
            if (isFurniture) {
                try {
                    items.add(Long.parseLong(f.checkKey().substring("FURNITURE:".length())));
                } catch (NumberFormatException e) {
                    // Not an item id: nothing to tell the inventories.
                }
            }
            jdbc.sql("""
                    UPDATE mnt_inspection_room_check
                    SET condition = CASE WHEN :isFurniture THEN 'GOOD' ELSE condition END,
                        result = 'PASS',
                        note = left(CASE WHEN note IS NULL OR note = '' THEN :repaired
                                         WHEN note LIKE '%' || :repaired || '%' THEN note
                                         ELSE note || ' · ' || :repaired END, 500)
                    WHERE inspection_room_id = :ir AND check_key = :key
                    """)
                    .param("isFurniture", isFurniture)
                    .param("repaired", repaired)
                    .param("ir", f.inspectionRoomId())
                    .param("key", f.checkKey())
                    .update();
        }
        List<FoundResult> foundResults = jdbc.sql("""
                SELECT x.inspection_room_id, x.item_id
                FROM mnt_inspection_result x
                WHERE x.created_request_id = :req AND x.result = 'FAIL'
                """).param("req", r.id())
                .query((rs, i) -> new FoundResult(rs.getLong(1), rs.getLong(2)))
                .list();
        for (FoundResult fr : foundResults) {
            jdbc.sql("""
                    UPDATE mnt_inspection_result
                    SET result = 'PASS',
                        note = left(CASE WHEN note IS NULL OR note = '' THEN :repaired
                                         WHEN note LIKE '%' || :repaired || '%' THEN note
                                         ELSE note || ' · ' || :repaired END, 500)
                    WHERE inspection_room_id = :ir AND item_id = :item
                    """)
                    .param("repaired", repaired)
                    .param("ir", fr.inspectionRoomId())
                    .param("item", fr.itemId())
                    .update();
        }
        Instant now = Instant.now(clock);
        for (long item : items) {
            events.publishEvent(new FurnitureRepaired(r.id(), r.code(), r.roomId(), item, r.reportedAt(), now));
        }
    }
}
