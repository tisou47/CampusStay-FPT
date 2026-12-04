package vn.fpt.campusstay.service.maintenance;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.security.BlockScope;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.security.Role;
import vn.fpt.campusstay.dto.setting.TermSummary;
import vn.fpt.campusstay.service.assignment.Residences;
import vn.fpt.campusstay.service.setting.TermCatalog;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.service.maintenance.InspectionRunService.Meters;
import vn.fpt.campusstay.service.maintenance.InspectionRunService.RoomCheck;

/** Reads the inspection screens share. */
@Component
class InspectionRunStore {

    record Run(long id, Long scheduleId, long buildingId, long checklistId, LocalDate date, Instant dueAt,
            Long inspectorId, String status) {
    }

    record RoomRow(long id, long roomId, String status, Meters meters) {
    }

    record Stored(long itemId, String result, String note, Long requestId) {
    }

    static final Map<String, String> RESULTS = Map.of("PASS", "Pass", "FAIL", "Fail", "NOT_CHECKED", "Not checked");

    record StoredCheck(String key, String result, String note, Long requestId, String condition) {
    }

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final BlockScope blockScope;
    private final Inventory inventory;
    private final TermCatalog terms;
    private final Residences residences;

    InspectionRunStore(JdbcClient jdbc, CurrentUser currentUser, BlockScope blockScope, Inventory inventory,
            TermCatalog terms, Residences residences) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.blockScope = blockScope;
        this.inventory = inventory;
        this.terms = terms;
        this.residences = residences;
    }

    /**
     * The Room's own checks: the residents it has now (not in a pre-arrival run: the Room is empty until its new
     * residents arrive, so there is nobody to count), and its furniture items.
     */
    List<RoomCheck> checks(long roomId, boolean preArrival) {
        List<RoomCheck> checks = new ArrayList<>();
        if (!preArrival) {
            int residents = terms.publishedTerms().stream().filter(TermSummary::current).findFirst()
                    .map(t -> residences.residents(roomId, t.id())).orElse(0);
            checks.add(new RoomCheck("people", "people", residents, null, null, null, null));
        }
        inventory.furnitureLines(roomId).forEach(f -> checks.add(new RoomCheck("furniture-" + f.id(), "furniture", null,
                f.assetCode(), f.type(), f.typeVi(), f.personal() ? f.bedLabel() : null)));
        return checks;
    }

    static String checkId(String key) {
        return key.equals("PEOPLE") ? "people" : "furniture-" + key.substring("FURNITURE:".length());
    }

    /** The run belongs to a pre-arrival schedule: its Rooms need their meters read. */
    boolean preArrival(Run run) {
        return run.scheduleId() != null && jdbc.sql("SELECT kind FROM mnt_inspection_schedule WHERE id = :id")
                .param("id", run.scheduleId()).query(String.class).optional().map("PRE_ARRIVAL"::equals).orElse(false);
    }

    /**
     * A run nobody holds (its inspector left or was disabled) is open to the Block's Staff (the scope was checked):
     * reading it is allowed, and the first one to change it takes it.
     */
    void requireAssigned(Run run, boolean lock) {
        if (run.inspectorId() == null && currentUser.require(Permission.PROCESS_MAINTENANCE).role() == Role.STAFF) {
            if (lock) {
                jdbc.sql("UPDATE mnt_inspection_run SET inspector_id = :me WHERE id = :id AND inspector_id IS NULL")
                        .param("me", currentUser.id()).param("id", run.id()).update();
            }
            return;
        }
        if (run.inspectorId() == null || run.inspectorId() != currentUser.id()) {
            throw ApiException.forbidden("INSPECTION_NOT_ASSIGNED",
                    "This inspection run is assigned to another staff member.");
        }
    }

    static void open(Run run) {
        if (run.status().equals("SUBMITTED")) {
            throw ApiException.conflict("RUN_SUBMITTED", "This inspection run is already submitted.");
        }
    }

    Run run(String id, boolean lock) {
        String value = id == null ? "" : id.trim().toUpperCase(Locale.ROOT).replaceFirst("^INS-", "");
        Run run = InspectionScheduleService.parse(value).flatMap(n -> jdbc.sql("SELECT * FROM mnt_inspection_run WHERE id = :id"
                + (lock ? " FOR UPDATE" : "")).param("id", n).query((rs, i) -> runRow(rs)).optional())
                .orElseThrow(() -> ApiException.notFound("This inspection run does not exist."));
        blockScope.check(run.buildingId());
        if (lock || currentUser.require(Permission.PROCESS_MAINTENANCE).role() == Role.STAFF) {
            requireAssigned(run, lock);
        }
        return run;
    }

    RoomRow room(Run run, String roomCode) {
        String code = roomCode == null ? "" : roomCode.trim();
        Map<Long, Inventory.BedSlot> info = roomInfo(run.buildingId());
        return roomRows(run.id()).stream()
                .filter(r -> info.containsKey(r.roomId()) && info.get(r.roomId()).roomCode().equalsIgnoreCase(code))
                .findFirst().orElseThrow(() -> ApiException.notFound("Room " + code + " is not in this run."));
    }

    List<RoomRow> roomRows(long runId) {
        return jdbc.sql("""
                SELECT id, room_id, status, electricity, water, meter_replaced FROM mnt_inspection_room
                WHERE run_id = :run ORDER BY id
                """).param("run", runId)
                .query((rs, i) -> new RoomRow(rs.getLong("id"), rs.getLong("room_id"), rs.getString("status"),
                        rs.getBigDecimal("electricity") == null ? null : new Meters(rs.getBigDecimal("electricity"),
                                rs.getBigDecimal("water"), rs.getBoolean("meter_replaced"))))
                .list();
    }

    Map<Long, List<Stored>> results(List<Long> roomIds) {
        if (roomIds.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("""
                SELECT s.inspection_room_id, s.item_id, s.result, s.note, s.created_request_id
                FROM mnt_inspection_result s JOIN mnt_checklist_item i ON i.id = s.item_id
                WHERE s.inspection_room_id IN (:rooms) ORDER BY i.sort_order, i.id
                """).param("rooms", roomIds)
                .query((rs, i) -> Map.entry(rs.getLong("inspection_room_id"), new Stored(rs.getLong("item_id"),
                        rs.getString("result"), rs.getString("note"), rs.getObject("created_request_id", Long.class))))
                .list().stream().collect(Collectors.groupingBy(Map.Entry::getKey, LinkedHashMap::new,
                        Collectors.mapping(Map.Entry::getValue, Collectors.toList())));
    }

    Map<Long, List<StoredCheck>> checkResults(List<Long> roomIds) {
        if (roomIds.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("""
                SELECT inspection_room_id, check_key, result, note, created_request_id, condition
                FROM mnt_inspection_room_check
                WHERE inspection_room_id IN (:rooms) ORDER BY (check_key = 'PEOPLE') DESC, check_key
                """).param("rooms", roomIds)
                .query((rs, i) -> Map.entry(rs.getLong("inspection_room_id"), new StoredCheck(rs.getString("check_key"),
                        rs.getString("result"), rs.getString("note"), rs.getObject("created_request_id", Long.class),
                        rs.getString("condition"))))
                .list().stream().collect(Collectors.groupingBy(Map.Entry::getKey, LinkedHashMap::new,
                        Collectors.mapping(Map.Entry::getValue, Collectors.toList())));
    }

    /** Room id → one of its Beds (Room code, floor, Room Type and Class). */
    Map<Long, Inventory.BedSlot> roomInfo(long buildingId) {
        Map<Long, Inventory.BedSlot> rooms = new HashMap<>();
        inventory.bedsOfBuilding(buildingId).forEach(b -> rooms.putIfAbsent(b.roomId(), b));
        return rooms;
    }

    static Run runRow(ResultSet rs) throws SQLException {
        return new Run(rs.getLong("id"), rs.getObject("schedule_id", Long.class), rs.getLong("building_id"),
                rs.getLong("checklist_id"), rs.getObject("run_date", LocalDate.class),
                rs.getTimestamp("due_at").toInstant(), rs.getObject("inspector_id", Long.class), rs.getString("status"));
    }
}
