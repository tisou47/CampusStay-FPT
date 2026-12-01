package vn.fpt.campusstay.service.inventory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.dto.setting.TermSummary;
import vn.fpt.campusstay.service.setting.Catalog;
import vn.fpt.campusstay.service.setting.TermCatalog;

/**
 * The Blocks as the campus map shows them to every signed-in user: who lives there (gender), how many Floors, the Room
 * Class of each Floor in the current Term and the Room Types. No occupancy and no people: general facts only. The
 * furniture of each Room Class is in {@code GET /catalog}.
 */
@Service
public class CampusBlockService {

    private static final Map<String, String> GENDERS = Map.of("M", "Male", "F", "Female");

    /** A Room Class and the Floors where it is used (ascending), with its Rooms. */
    public record ClassFloors(String roomClassId, String roomClass, List<Integer> floors, long rooms) {
    }

    /** A Room Type of the Block and how many of its Rooms there are. */
    public record TypeCount(String roomTypeId, String roomType, int beds, long rooms) {
    }

    public record CampusBlock(String code, String name, String gender, String status, int floors, long rooms, long beds,
            List<ClassFloors> classes, List<TypeCount> roomTypes) {
    }

    public record CampusBlocks(List<CampusBlock> items) {
    }

    private record Building(long id, String code, String name, String gender, String status) {
    }

    private final JdbcClient jdbc;
    private final Catalog catalog;
    private final TermCatalog terms;

    public CampusBlockService(JdbcClient jdbc, Catalog catalog, TermCatalog terms) {
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.terms = terms;
    }

    @Transactional(readOnly = true)
    public CampusBlocks blocks() {
        Long term = terms.publishedTerms().stream().filter(TermSummary::current).map(TermSummary::id).findFirst()
                .orElse(null);
        Map<Long, String> classNames = catalog.roomClasses().stream()
                .collect(Collectors.toMap(Catalog.RoomClassInfo::id, Catalog.RoomClassInfo::name));
        Map<Long, Catalog.RoomTypeInfo> types = catalog.roomTypes().stream()
                .collect(Collectors.toMap(Catalog.RoomTypeInfo::id, t -> t, (a, b) -> a));

        Map<Long, Integer> floorsOf = new HashMap<>();
        jdbc.sql("SELECT building_id, count(*) AS n FROM inv_floor GROUP BY building_id")
                .query((rs, i) -> Map.entry(rs.getLong("building_id"), rs.getInt("n")))
                .list()
                .forEach(e -> floorsOf.put(e.getKey(), e.getValue()));

        // Building → Room Class → (Floors, Rooms), with the class in effect in the current Term.
        Map<Long, Map<Long, TreeSet<Integer>>> classFloors = new HashMap<>();
        Map<Long, Map<Long, Long>> classRooms = new HashMap<>();
        jdbc.sql("""
                SELECT r.building_id, f.floor_no, inv_room_class_in(r.id, CAST(:term AS BIGINT)) AS class_id, count(*) AS n
                FROM inv_room r JOIN inv_floor f ON f.id = r.floor_id
                WHERE r.status <> 'RETIRED'
                GROUP BY r.building_id, f.floor_no, class_id
                """)
                .param("term", term)
                .query((rs, i) -> new long[] { rs.getLong("building_id"), rs.getInt("floor_no"), rs.getLong("class_id"),
                        rs.getLong("n") })
                .list()
                .forEach(r -> {
                    classFloors.computeIfAbsent(r[0], k -> new TreeMap<>()).computeIfAbsent(r[2], k -> new TreeSet<>())
                            .add((int) r[1]);
                    classRooms.computeIfAbsent(r[0], k -> new HashMap<>()).merge(r[2], r[3], Long::sum);
                });

        Map<Long, Map<Long, Long>> typeRooms = new HashMap<>();
        jdbc.sql("""
                SELECT building_id, room_type_id, count(*) AS n FROM inv_room WHERE status <> 'RETIRED'
                GROUP BY building_id, room_type_id
                """)
                .query((rs, i) -> new long[] { rs.getLong("building_id"), rs.getLong("room_type_id"), rs.getLong("n") })
                .list()
                .forEach(r -> typeRooms.computeIfAbsent(r[0], k -> new TreeMap<>()).put(r[1], r[2]));

        Map<Long, Long> bedsOf = new HashMap<>();
        jdbc.sql("""
                SELECT r.building_id, count(*) AS n FROM inv_bed b JOIN inv_room r ON r.id = b.room_id
                WHERE b.status <> 'RETIRED' AND r.status <> 'RETIRED' GROUP BY r.building_id
                """)
                .query((rs, i) -> Map.entry(rs.getLong("building_id"), rs.getLong("n")))
                .list()
                .forEach(e -> bedsOf.put(e.getKey(), e.getValue()));

        List<CampusBlock> items = new ArrayList<>();
        for (Building b : jdbc.sql("SELECT id, code, name, gender, status FROM inv_building ORDER BY code")
                .query((rs, i) -> new Building(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                        rs.getString("gender"), rs.getString("status")))
                .list()) {
            List<ClassFloors> classes = new ArrayList<>();
            classFloors.getOrDefault(b.id(), Map.of()).forEach((classId, floors) -> classes.add(new ClassFloors(
                    String.valueOf(classId), classNames.getOrDefault(classId, ""), List.copyOf(floors),
                    classRooms.get(b.id()).get(classId))));
            classes.sort((x, y) -> Integer.compare(x.floors().getFirst(), y.floors().getFirst()));
            List<TypeCount> roomTypes = new ArrayList<>();
            typeRooms.getOrDefault(b.id(), Map.of()).forEach((typeId, n) -> {
                Catalog.RoomTypeInfo t = types.get(typeId);
                roomTypes.add(new TypeCount(String.valueOf(typeId), t == null ? "" : t.name(), t == null ? 0 : t.beds(), n));
            });
            roomTypes.sort((x, y) -> Integer.compare(x.beds(), y.beds()));
            long rooms = classRooms.getOrDefault(b.id(), Map.of()).values().stream().mapToLong(Long::longValue).sum();
            items.add(new CampusBlock(b.code(), b.name(), GENDERS.getOrDefault(b.gender(), b.gender()),
                    "ACTIVE".equals(b.status()) ? "Active" : "Inactive", floorsOf.getOrDefault(b.id(), 0), rooms,
                    bedsOf.getOrDefault(b.id(), 0L), classes, roomTypes));
        }
        return new CampusBlocks(items);
    }
}
