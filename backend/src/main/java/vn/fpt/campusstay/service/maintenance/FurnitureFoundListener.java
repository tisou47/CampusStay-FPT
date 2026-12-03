package vn.fpt.campusstay.service.maintenance;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.event.FurnitureFoundDamaged;
import vn.fpt.campusstay.event.FurnitureRepairLogged;
import vn.fpt.campusstay.event.MaintenanceReported;
import vn.fpt.campusstay.repository.maintenance.RequestStore;
import vn.fpt.campusstay.service.inventory.Inventory;

/**
 * A final check-in inventory (or check-out) found an item Damaged or Missing: a Missing item is replaced by a spare
 * from the Block store when there is one, otherwise (and for a Damaged item) a Furniture Maintenance Request names
 * the item, unless one is already open for it. Same transaction as the inventory.
 */
@Component
class FurnitureFoundListener {

    private record Room(long buildingId, String code) {
    }

    private final JdbcClient jdbc;
    private final Inventory inventory;
    private final RequestStore requests;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final MaintenanceLevels levels;

    FurnitureFoundListener(JdbcClient jdbc, Inventory inventory, RequestStore requests, ApplicationEventPublisher events,
            Clock clock, MaintenanceLevels levels) {
        this.levels = levels;
        this.jdbc = jdbc;
        this.inventory = inventory;
        this.requests = requests;
        this.events = events;
        this.clock = clock;
    }

    // Same transaction: the found damage becomes a request together with the inspection.
    @EventListener
    void on(FurnitureFoundDamaged found) {
        // A request a Staff member's own work opens (an inventory they checked, a check-out they did) is theirs at
        // once; only a student's own report waits for routing (user decision 03/12/2026).
        FurnitureFoundDamaged e = found.assignTo() != null ? found : staffReporter(found.reporterId())
                .map(staff -> new FurnitureFoundDamaged(found.roomId(), found.furnitureItemId(), found.condition(),
                        found.note(), found.reporterId(), found.source(), found.openRequest(), staff))
                .orElse(found);
        events.publishEvent(new vn.fpt.campusstay.event.FurnitureDamaged(e.furnitureItemId(), e.condition(),
                "Found " + e.condition().toLowerCase() + " in " + e.source(), e.reporterId()));
        boolean open = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM mnt_request WHERE furniture_item_id = :item
                               AND status NOT IN ('RESOLVED', 'CLOSED'))
                """).param("item", e.furnitureItemId()).query(Boolean.class).single();
        Inventory.FurnitureLine line = inventory.furnitureLines(e.roomId()).stream()
                .filter(l -> l.id() == e.furnitureItemId()).findFirst().orElse(null);
        if (open) {
            worsen(e, line);
            return;
        }
        if (line == null) {
            return;
        }
        if (e.condition().equals("MISSING") && !e.openRequest()) {
            Optional<String> spare = inventory.planRestock(e.roomId(), line.typeId(),
                    "Missing in " + e.source() + " (" + line.assetCode() + ")", e.reporterId());
            if (spare.isPresent()) {
                return;
            }
        }
        Room room = jdbc.sql("SELECT building_id, code FROM inv_room WHERE id = :id").param("id", e.roomId())
                .query((rs, i) -> new Room(rs.getLong("building_id"), rs.getString("code"))).single();
        // Admin › Maintenance levels: the rule for the item's type and condition, urgent when that level is.
        String priority = levels.priorityForFurniture(line.typeId(), e.condition());
        String urgency = levels.urgencyOf(priority);
        Instant now = Instant.now(clock);
        String title = line.type() + " " + line.assetCode() + (e.condition().equals("MISSING") ? " is missing"
                : " needs a repair");
        String description = (e.note() == null || e.note().isBlank() ? "" : e.note().trim() + " · ")
                + "Found in " + e.source() + ".";
        Long termId = jdbc.sql("""
                SELECT id FROM cfg_term WHERE status = 'PUBLISHED' ORDER BY stay_start DESC, id DESC LIMIT 1
                """).query(Long.class).optional().orElse(null);
        record Created(long id, String code) {
        }
        Created row = jdbc.sql("""
                WITH next AS (SELECT nextval(pg_get_serial_sequence('mnt_request', 'id')) AS id)
                INSERT INTO mnt_request (id, code, room_id, building_id, room_code, reporter_id, source, title,
                                         description, category, location, urgency, priority, staff_may_enter,
                                         reported_at, furniture_item_id, term_id, rule_condition, assignee_id, status)
                OVERRIDING SYSTEM VALUE
                SELECT id, 'MR-' || lpad(id::text, greatest(6, length(id::text)), '0'), :room, :building, :roomCode,
                       :reporter, 'STAFF', :title, :description, 'FURNITURE', 'ROOM', :urgency, :priority, TRUE, :now,
                       :item, :term, :ruleCondition, :assignee,
                       CASE WHEN :assignee::bigint IS NULL THEN 'SUBMITTED' ELSE 'ASSIGNED' END
                FROM next
                RETURNING id, code
                """)
                .param("room", e.roomId()).param("building", room.buildingId()).param("roomCode", room.code())
                .param("reporter", e.reporterId()).param("title", title.length() > 150 ? title.substring(0, 150) : title)
                .param("description", description.length() > 2000 ? description.substring(0, 2000) : description)
                .param("now", Timestamp.from(now)).param("item", e.furnitureItemId()).param("term", termId)
                .param("urgency", urgency).param("priority", priority).param("ruleCondition", MaintenanceLevels.ruleCondition(e.condition()))
                .param("assignee", e.assignTo())
                .query((rs, i) -> new Created(rs.getLong("id"), rs.getString("code"))).single();
        requests.event(row.id(), e.reporterId(), "STAFF", "Created from " + e.source(), null, false, now);
        if (e.assignTo() != null) {
            // The Staff member who found it in the Room takes it at once, like an inspection's inspector.
            String name = jdbc.sql("SELECT display_name FROM auth_user WHERE id = :id").param("id", e.assignTo())
                    .query(String.class).optional().orElse("Staff");
            requests.event(row.id(), null, null, "Assigned to " + name + " (found it in the Room)", null, false, now);
        }
        events.publishEvent(new MaintenanceReported(row.id(), row.code(), room.buildingId(), "FURNITURE", urgency));
        events.publishEvent(new FurnitureRepairLogged(e.furnitureItemId(), row.code(), title, "Reported", e.reporterId()));
    }

    private Optional<Long> staffReporter(long userId) {
        return jdbc.sql("SELECT id FROM auth_user WHERE id = :id AND role = 'STAFF'").param("id", userId)
                .query(Long.class).optional();
    }

    private static final List<String> CONDITION_ORDER = List.of("WORN", "DAMAGED", "MISSING");

    /**
     * The item already has an open request: when this finding is worse than the one the request was opened for
     * (Worn → Damaged, say), the request takes the worse condition and the priority Admin › Maintenance levels give it
     * (user decision 03/12/2026). A student's request and a failed checklist item keep their own basis.
     */
    private void worsen(FurnitureFoundDamaged e, Inventory.FurnitureLine line) {
        String found = MaintenanceLevels.ruleCondition(e.condition());
        if (e.assignTo() != null) {
            // The Staff member who found it takes the item's requests still waiting for someone: one person handles
            // every request of the inventory they did (user decision 03/12/2026).
            String name = jdbc.sql("SELECT display_name FROM auth_user WHERE id = :id").param("id", e.assignTo())
                    .query(String.class).optional().orElse("Staff");
            List<Long> taken = jdbc.sql("""
                    UPDATE mnt_request SET assignee_id = :staff, status = 'ASSIGNED', version = version + 1
                    WHERE furniture_item_id = :item AND status = 'SUBMITTED' AND assignee_id IS NULL
                    RETURNING id
                    """).param("staff", e.assignTo()).param("item", e.furnitureItemId()).query(Long.class).list();
            Instant at = Instant.now(clock);
            taken.forEach(id -> requests.event(id, null, null, "Assigned to " + name + " (found it in the Room)", null,
                    false, at));
        }
        record Open(long id, String condition, String priority) {
        }
        List<Open> rows = jdbc.sql("""
                SELECT id, rule_condition, priority FROM mnt_request
                WHERE furniture_item_id = :item AND status NOT IN ('RESOLVED', 'CLOSED')
                  AND source <> 'STUDENT' AND rule_severity IS NULL
                FOR UPDATE
                """).param("item", e.furnitureItemId())
                .query((rs, i) -> new Open(rs.getLong("id"), rs.getString("rule_condition"), rs.getString("priority")))
                .list();
        Instant now = Instant.now(clock);
        for (Open o : rows) {
            String before = MaintenanceLevels.ruleCondition(o.condition());
            if (CONDITION_ORDER.indexOf(found) <= CONDITION_ORDER.indexOf(before)) {
                continue;
            }
            String priority = levels.priorityForFurniture(line == null ? null : line.typeId(), found);
            jdbc.sql("UPDATE mnt_request SET rule_condition = :c, priority = :p, urgency = :u WHERE id = :id")
                    .param("c", found).param("p", priority).param("u", levels.urgencyOf(priority))
                    .param("id", o.id()).update();
            String text = "Found " + found.toLowerCase(Locale.ROOT) + " in " + e.source()
                    + (priority.equals(o.priority()) ? "" : "; priority set to " + levels.priorityLabel(priority));
            requests.event(o.id(), e.reporterId(), "STAFF", text, null, true, now);
        }
    }
}
