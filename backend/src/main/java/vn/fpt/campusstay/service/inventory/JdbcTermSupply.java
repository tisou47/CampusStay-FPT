package vn.fpt.campusstay.service.inventory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.service.setting.TermSupply;

/** Implements Settings's {@link TermSupply} port: Blocks, Rooms and the Beds of a Term per Room Type × Room Class. */
@Component
@Transactional(readOnly = true)
class JdbcTermSupply implements TermSupply {

    private final JdbcClient jdbc;
    private final RoomConformance conformance;

    JdbcTermSupply(JdbcClient jdbc, RoomConformance conformance) {
        this.jdbc = jdbc;
        this.conformance = conformance;
    }

    @Override
    public List<Row> supply(long termId) {
        record RoomRow(long id, long buildingId, String block, String gender, long typeId, long classId, int beds) {
        }
        List<RoomRow> all = jdbc.sql("""
                SELECT r.id, r.building_id, bu.code, trim(bu.gender) AS gender, r.room_type_id,
                       inv_room_class_in(r.id, :term) AS class_id,
                       (SELECT count(*) FROM inv_bed b WHERE b.room_id = r.id AND b.status = 'IN_SERVICE') AS beds
                FROM inv_room r JOIN inv_building bu ON bu.id = r.building_id
                WHERE r.status = 'IN_SERVICE' AND bu.status = 'ACTIVE'
                ORDER BY bu.code, r.code
                """)
                .param("term", termId)
                .query((rs, i) -> new RoomRow(rs.getLong("id"), rs.getLong("building_id"), rs.getString("code"),
                        rs.getString("gender"), rs.getLong("room_type_id"), rs.getLong("class_id"), rs.getInt("beds")))
                .list();
        Map<Long, Long> classByRoom = new HashMap<>();
        all.forEach(r -> classByRoom.put(r.id(), r.classId()));
        Map<Long, RoomClassService.Conformance> matches = conformance.of(classByRoom);
        Map<String, Row> rows = new LinkedHashMap<>();
        for (RoomRow r : all) {
            String key = r.block() + ":" + r.typeId() + ":" + r.classId();
            Row row = rows.getOrDefault(key, new Row(r.buildingId(), r.block(), r.gender(), r.typeId(), r.classId(), 0, 0,
                    0));
            boolean off = matches.containsKey(r.id())
                    && RoomConformance.DOES_NOT_MATCH.equals(matches.get(r.id()).status());
            rows.put(key, new Row(row.buildingId(), row.block(), row.gender(), row.roomTypeId(), row.roomClassId(),
                    row.rooms() + 1, row.beds() + r.beds(), row.roomsNotMatching() + (off ? 1 : 0)));
        }
        return List.copyOf(rows.values());
    }

    @Override
    public Map<Long, List<Furniture>> classFurniture() {
        Map<Long, List<Furniture>> result = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT q.room_class_id, t.name, t.name_vi, q.quantity FROM inv_room_class_requirement q
                JOIN inv_furniture_type t ON t.id = q.furniture_type_id ORDER BY t.sort_order, t.name
                """)
                .query(rs -> {
                    result.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                            .add(new Furniture(rs.getString(2), rs.getString(3), rs.getInt(4)));
                });
        return result;
    }
}
