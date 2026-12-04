package vn.fpt.campusstay.service.inventory;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.service.auth.BlockDirectory;
import vn.fpt.campusstay.service.inventory.FurnitureService.Location;

/** Reads and writes the furniture screens share. */
@Component
class FurnitureStore {

    /** Where an item is: in a Room or in the store of a Block. */
    record Place(Long roomId, long buildingId, String room, String block) {

        String label() {
            return room != null ? "Room " + room : "Block " + block + " store";
        }

        Location location() {
            return new Location(room != null ? "Room" : "Store", room, block);
        }
    }

    record Item(long id, String assetCode, String typeName, String status, Place place) {
    }

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final BlockDirectory blocks;
    private final Clock clock;

    FurnitureStore(JdbcClient jdbc, CurrentUser currentUser, BlockDirectory blocks, Clock clock) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.blocks = blocks;
        this.clock = clock;
    }

    /** A Room (by code) or the store of a Block (by code). */
    Place target(String room, String block) {
        if (room != null && !room.isBlank()) {
            record Row(long id, long buildingId, String code, String block) {
            }
            Row r = jdbc.sql("""
                    SELECT r.id, r.building_id, r.code, b.code AS block FROM inv_room r JOIN inv_building b ON b.id = r.building_id
                    WHERE upper(r.code) = upper(:code) AND r.status <> 'RETIRED'
                    """).param("code", room.trim())
                    .query((rs, i) -> new Row(rs.getLong("id"), rs.getLong("building_id"), rs.getString("code"),
                            rs.getString("block")))
                    .optional().orElseThrow(() -> ApiException.notFound("Room " + room.trim() + " does not exist."));
            if (block != null && !block.isBlank() && !r.block().equalsIgnoreCase(block.trim())) {
                throw FieldErrors.single("room", "Room " + r.code() + " is not in Block " + block.trim() + ".");
            }
            return new Place(r.id(), r.buildingId(), r.code(), r.block());
        }
        long buildingId = blocks.findIdByCode(block.trim())
                .orElseThrow(() -> ApiException.notFound("Block " + block.trim() + " does not exist."));
        return storePlace(buildingId);
    }

    Place storePlace(long buildingId) {
        String code = jdbc.sql("SELECT code FROM inv_building WHERE id = :id").param("id", buildingId)
                .query(String.class).single();
        return new Place(null, buildingId, null, code);
    }

    /** Items locked in id order, with where they are; an unknown id is 404. */
    List<Item> lock(List<Long> ids) {
        List<Item> items = jdbc.sql("""
                SELECT i.id, i.asset_code, t.name, i.status, i.room_id, r.code AS room,
                       COALESCE(r.building_id, i.store_building_id) AS building_id, COALESCE(rb.code, sb.code) AS block
                FROM inv_furniture_item i JOIN inv_furniture_type t ON t.id = i.furniture_type_id
                LEFT JOIN inv_room r ON r.id = i.room_id LEFT JOIN inv_building rb ON rb.id = r.building_id
                LEFT JOIN inv_building sb ON sb.id = i.store_building_id
                WHERE i.id IN (:ids) ORDER BY i.id FOR UPDATE OF i
                """).param("ids", ids)
                .query((rs, i) -> new Item(rs.getLong("id"), rs.getString("asset_code"), rs.getString("name"),
                        rs.getString("status"), new Place(rs.getObject("room_id", Long.class), rs.getLong("building_id"),
                                rs.getString("room"), rs.getString("block"))))
                .list();
        if (items.size() != ids.size()) {
            throw ApiException.notFound("This furniture item does not exist.");
        }
        return items;
    }

    void event(long itemId, String kind, String from, String to, String reason) {
        jdbc.sql("""
                INSERT INTO inv_furniture_event (item_id, kind, from_value, to_value, reason, by_user, at)
                VALUES (:item, :kind, :from, :to, :reason, :by, :now)
                """)
                .param("item", itemId).param("kind", kind).param("from", from).param("to", to).param("reason", reason)
                .param("by", currentUser.id()).param("now", Timestamp.from(Instant.now(clock)))
                .update();
    }

    static Location location(String room, String block) {
        return new Location(room != null ? "Room" : "Store", room, block);
    }

    static Map<String, String> statuses() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("IN_USE", "In use");
        m.put("BROKEN", "Broken");
        m.put("IN_REPAIR", "In repair");
        m.put("IN_STORE", "In store");
        m.put("DISPOSED", "Disposed");
        return m;
    }
}
