package vn.fpt.campusstay.service.assignment;

import java.sql.Timestamp;

import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.event.FurnitureRepaired;

/**
 * Report 1 of a check-in inventory follows its repairs (user decision 02/12/2026, ADR-33): when the Maintenance Request
 * filed on an item before the inventory opened (so it came from the Room's record) is done, the item records the
 * request and the time. The snapshot {@code baseline_condition} stays as the record was made; what each report shows
 * from it is in {@link HandoverCore.ItemRow}. Same transaction as the repair.
 */
@Component
class HandoverRepairs {

    private final JdbcClient jdbc;

    HandoverRepairs(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @EventListener
    void on(FurnitureRepaired e) {
        jdbc.sql("""
                UPDATE asg_handover_item i
                SET baseline_repair_code = :code, baseline_repaired_at = :at
                FROM asg_handover h
                WHERE h.id = i.handover_id AND h.room_id = :room AND i.furniture_item_id = :item
                  AND h.status <> 'CANCELLED'
                  AND (h.opened_at IS NULL OR h.opened_at >= :reported)
                  AND i.baseline_condition IN ('WORN', 'DAMAGED', 'MISSING')
                  AND i.baseline_repaired_at IS NULL
                """)
                .param("code", e.requestCode())
                .param("at", Timestamp.from(e.doneAt()))
                .param("room", e.roomId())
                .param("item", e.itemId())
                .param("reported", Timestamp.from(e.reportedAt()))
                .update();
    }
}
