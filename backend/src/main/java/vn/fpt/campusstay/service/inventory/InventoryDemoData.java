package vn.fpt.campusstay.service.inventory;

import java.sql.Timestamp;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.common.demo.DemoData;
import vn.fpt.campusstay.common.demo.DemoScripts;

/**
 * Inventory's demo part: Room Classes per Term, door codes and their tasks. Furniture, Rooms and Beds are base
 * data and stay. Every Room in service gets a random door code, confirmed on the lock by its Block's Staff a week
 * before Term N (only when {@code DOOR_CODE_KEY} is set; without it the door-code screens are off anyway).
 */
@Component
class InventoryDemoData implements DemoData {

    private record Room(long id, long staffId) {
    }

    private final JdbcTemplate jdbc;
    private final DoorCodeCipher cipher;
    private final FurnitureBeds beds;

    InventoryDemoData(JdbcTemplate jdbc, DoorCodeCipher cipher, FurnitureBeds beds) {
        this.beds = beds;
        this.jdbc = jdbc;
        this.cipher = cipher;
    }

    @Override
    public int order() {
        return 20;
    }

    @Override
    public void clear() {
        jdbc.execute("DELETE FROM inv_furniture_move WHERE status = 'PLANNED'");
        // Items moved while trying a stage (a spare taken from the store in an inspection, an Admin move) go back where
        // the base data put them: the place their first move left (the base data has no move).
        jdbc.execute("""
                UPDATE inv_furniture_item i SET room_id = f.from_room_id, store_building_id = f.from_store_building_id,
                       bed_id = NULL, condition = 'GOOD',
                       status = CASE WHEN i.status = 'DISPOSED' THEN 'DISPOSED'
                                     WHEN f.from_room_id IS NULL THEN 'IN_STORE' ELSE 'IN_USE' END,
                       updated_at = app_now(), version = i.version + 1
                FROM (SELECT DISTINCT ON (item_id) item_id, from_room_id, from_store_building_id
                      FROM inv_furniture_move WHERE status = 'DONE' ORDER BY item_id, closed_at, id) f
                WHERE i.id = f.item_id
                """);
        jdbc.execute("""
                DELETE FROM inv_furniture_event WHERE kind = 'MOVED'
                  AND item_id IN (SELECT item_id FROM inv_furniture_move WHERE status = 'DONE')
                """);
        boolean moved = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM inv_furniture_move)", Boolean.class));
        jdbc.execute("DELETE FROM inv_furniture_move");
        jdbc.execute("DELETE FROM inv_door_code_task");
        jdbc.execute("DELETE FROM inv_door_code");
        jdbc.execute("DELETE FROM inv_room_class_term");
        // Furniture history (status changes, repairs) is business data: the base data has none.
        jdbc.execute("DELETE FROM inv_furniture_event WHERE kind IN ('STATUS', 'REPAIR')");
        // Damage recorded while trying a stage (inspections, inventories, check-outs) goes with the business data:
        // the base data has no broken item.
        jdbc.execute("""
                UPDATE inv_furniture_item SET status = CASE WHEN room_id IS NULL THEN 'IN_STORE' ELSE 'IN_USE' END,
                       condition = 'GOOD', updated_at = app_now(), version = version + 1
                WHERE status IN ('BROKEN', 'IN_REPAIR') OR condition <> 'GOOD'
                """);
        if (moved) {
            beds.relink(null); // personal items back in their Room take their Bed again
        }
    }

    @Override
    public void load(Stage stage) {
        DemoScripts.run(jdbc, "inv.sql", stage);
        if (!cipher.enabled()) {
            return;
        }
        List<Room> rooms = jdbc.query("""
                SELECT r.id, s.id AS staff FROM inv_room r JOIN inv_building b ON b.id = r.building_id
                JOIN demo_staff s ON s.account = 'staff' || lower(b.code) || '01'
                WHERE r.status = 'IN_SERVICE' ORDER BY r.id
                """, (rs, i) -> new Room(rs.getLong("id"), rs.getLong("staff")));
        Timestamp at = jdbc.queryForObject("SELECT ((n_start - 7) + TIME '10:00') AT TIME ZONE 'Asia/Ho_Chi_Minh' FROM demo_t",
                Timestamp.class);
        jdbc.batchUpdate("""
                INSERT INTO inv_door_code (room_id, code_cipher, status, source, proposed_by, proposed_at, confirmed_by,
                                           confirmed_at)
                VALUES (?, ?, 'ACTIVE', 'RANDOM', ?, ?, ?, ?)
                """, rooms, 500, (ps, room) -> {
            ps.setLong(1, room.id());
            ps.setString(2, cipher.encrypt(cipher.random()));
            ps.setLong(3, room.staffId());
            ps.setTimestamp(4, at);
            ps.setLong(5, room.staffId());
            ps.setTimestamp(6, at);
        });
        if ("D".equals(stage.code())) {
            rotateForCheckIn();
        } else {
            awaitA901Code();
        }
    }

    /**
     * Stages A–C: A-901 waits for a new door code (its last resident left), so S40, paid with an approved late arrival,
     * does not receive the Room yet. A-901 already has its report 1 (mnt.sql); once staffa01 confirms its new code, the release gives S40 the
     * code and opens their check-in inventory by itself (user decision 25/11/2026: no start button).
     */
    private void awaitA901Code() {
        jdbc.update("""
                INSERT INTO inv_door_code_task (room_id, reason, created_at)
                SELECT r.id, 'CHECK_OUT', t.now - interval '1 day' FROM inv_room r CROSS JOIN demo_t t
                WHERE r.code = 'A-901'
                  AND NOT EXISTS (SELECT 1 FROM inv_door_code_task k WHERE k.room_id = r.id AND k.done_at IS NULL)
                """);
    }

    /**
     * Check-in week (D): Staff set a new code on every Room a leaver left during the inspection, the day before
     * check-in opened, except the Room of D8 (its code is still to set, so its new residents wait) and A-803.
     */
    private void rotateForCheckIn() {
        jdbc.update("""
                INSERT INTO inv_door_code_task (room_id, reason, created_at)
                SELECT c.room_id, 'CHECK_OUT', ((t.n_end + 1) + TIME '09:00') AT TIME ZONE 'Asia/Ho_Chi_Minh'
                FROM demo_checkin c CROSS JOIN demo_t t
                WHERE c.named = 8
                  AND NOT EXISTS (SELECT 1 FROM inv_door_code_task k WHERE k.room_id = c.room_id AND k.done_at IS NULL)
                """);
        jdbc.update("""
                UPDATE inv_door_code d SET proposed_at = ((t.n_end + 2) + TIME '11:00') AT TIME ZONE 'Asia/Ho_Chi_Minh',
                       confirmed_at = ((t.n_end + 2) + TIME '11:30') AT TIME ZONE 'Asia/Ho_Chi_Minh'
                FROM demo_t t, inv_door_code_task k JOIN inv_room r ON r.id = k.room_id
                WHERE d.room_id = k.room_id AND d.status = 'ACTIVE' AND k.done_at IS NULL AND r.code <> 'A-803'
                  AND k.room_id <> coalesce((SELECT room_id FROM demo_checkin WHERE named = 8), -1)
                """);
        jdbc.update("""
                UPDATE inv_door_code_task k SET done_at = ((t.n_end + 2) + TIME '11:30') AT TIME ZONE 'Asia/Ho_Chi_Minh',
                       door_code_id = d.id
                FROM demo_t t, inv_door_code d JOIN inv_room r ON r.id = d.room_id
                WHERE d.room_id = k.room_id AND d.status = 'ACTIVE' AND k.done_at IS NULL AND r.code <> 'A-803'
                  AND k.room_id <> coalesce((SELECT room_id FROM demo_checkin WHERE named = 8), -1)
                """);
    }
}
