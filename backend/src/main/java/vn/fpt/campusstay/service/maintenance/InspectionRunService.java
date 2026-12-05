package vn.fpt.campusstay.service.maintenance;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.security.Role;
import vn.fpt.campusstay.service.auth.UserDirectory;
import vn.fpt.campusstay.dto.setting.TermSummary;
import vn.fpt.campusstay.event.FurnitureRepairLogged;
import vn.fpt.campusstay.service.setting.TermCatalog;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.event.MaintenanceReported;
import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.repository.maintenance.RequestStore;
import vn.fpt.campusstay.service.maintenance.InspectionRunStore.RoomRow;
import vn.fpt.campusstay.service.maintenance.InspectionRunStore.Run;
import vn.fpt.campusstay.service.maintenance.InspectionRunStore.Stored;
import vn.fpt.campusstay.service.maintenance.InspectionRunStore.StoredCheck;

/**
 * Staff › Inspections: the run of the day, Room by Room. A failed item creates a
 * Maintenance Request in the item's category (when the schedule asks for it), with
 * the priority its severity sets, and routing rules assign it like any new request.
 * Each Room also has its own checks (spec §6.19): the number of people matches the
 * residents, and every furniture item in it; a failed item's request names the item.
 */
@Service
public class InspectionRunService {

    public record ChecklistView(String name, String version, List<ChecklistService.Item> items) {
    }

    /**
     * @param status Open (Staff fill it in), Paused (its schedule is paused: read only until resumed) or Submitted
     *               (read only); {@code mine}: assigned to the user
     */
    public record RunView(String id, LocalDate date, Instant dueAt, String scheduleName, String scope, int rooms,
            int inspected, int failed, int unreachable, String inspectorName, ChecklistView checklist, String status,
            String block, boolean mine, boolean overdue, List<Inventory.ConditionLevel> conditionLevels) {
    }

    /** The runs of the Blocks: open ones (the user's first) and the ones sent in the last days. */
    public record RunsPage(List<RunView> items) {
    }

    /** A photo of the inspection: of a furniture check ({@code itemId}) or of the meters (null). */
    public record Photo(String id, String itemId, String url) {
    }

    public record Current(RunView run) {
    }

    /**
     * @param result    Pass, Fail or Not checked
     * @param condition for a furniture check: Good, Worn, Damaged or Missing (sets the result: Good and Worn pass)
     * @param restock   for a Damaged or Missing item: replace it with a spare of its type from the Block store
     * @param spareId   with {@code restock}: the store item Staff chose (from {@code GET …/spares}); none = the first
     *                  free one
     */
    public record Result(String itemId, String result, String note, String condition, Boolean restock,
            String requestCode, String requestStatus, Instant repairedAt, String spareId) {

        public Result(String itemId, String result, String note, String condition, Boolean restock, String spareId) {
            this(itemId, result, note, condition, restock, null, null, null, spareId);
        }

        public Result(String itemId, String result, String note, String condition, Boolean restock) {
            this(itemId, result, note, condition, restock, null, null, null, null);
        }

        public Result(String itemId, String result, String note) {
            this(itemId, result, note, null, null, null, null, null, null);
        }
    }

    /**
     * A check of the Room itself, answered like a checklist item ({@link Result#itemId()} = {@code id}).
     *
     * @param id         {@code people}, or {@code furniture-<item id>}
     * @param kind       {@code people} or {@code furniture}
     * @param expected   for {@code people}: the residents the Room has now
     * @param bed        for a personal item: the label of its Bed; null for a shared item
     * @param replacedBy the item was replaced in this inspection by this spare (asset code) and went to the store
     * @param replaces   the item came from the store in this inspection to replace this one (asset code)
     */
    public record RoomCheck(String id, String kind, Integer expected, String assetCode, String type, String typeVi,
            String bed, String replacedBy, String replaces) {

        RoomCheck(String id, String kind, Integer expected, String assetCode, String type, String typeVi, String bed) {
            this(id, kind, expected, assetCode, type, typeVi, bed, null, null);
        }
    }

    /** A free item of the Block store that can replace a Room's item of the same type. */
    public record SpareView(String id, String assetCode, String type, String typeVi, String condition, String note,
            String block) {
    }

    public record SparesPage(List<SpareView> items) {
    }

    /** The Room's meters read in the inspection; {@code replaced}: a new meter (the reading may be lower). */
    public record Meters(java.math.BigDecimal electricity, java.math.BigDecimal water, Boolean replaced) {
    }

    /** The Room's latest recorded meters before this inspection, shown to Staff as a reference note. */
    public record PreviousMeters(java.math.BigDecimal electricity, java.math.BigDecimal water, LocalDate date) {
    }

    /**
     * @param status        To do, In progress, Done or Not reachable
     * @param checks        the Room's own checks; their answers are in {@code results} too
     * @param meters        the readings recorded, null before
     * @param metersNeeded  a pre-arrival inspection: the Room is done only with its meters
     * @param previousMeters the Room's latest reading and date, for Staff comparison
     */
    public record RoomItem(String room, String roomTypeName, String roomClassName, String status, List<Result> results,
            List<RoomCheck> checks, Meters meters, boolean metersNeeded, PreviousMeters previousMeters,
            List<Photo> photos, java.time.Instant inspectedAt, List<String> createdRequests) {
    }

    public record RoomsPage(List<RoomItem> items, long total) {
    }

    public record Saved(List<String> createdRequests) {
    }

    public record Upcoming(String id, LocalDate date, String scope, String scheduleName) {
    }

    public record UpcomingPage(List<Upcoming> items) {
    }

    private record NewRequest(long id, String code) {
    }

    private record Choice(String result, String note, String condition, boolean restock, Long spareId) {
    }

    /** Furniture conditions (V75): Good and Worn pass, Damaged and Missing fail. */
    static final Map<String, String> CONDITIONS = new LinkedHashMap<>();

    static {
        CONDITIONS.put("GOOD", "Good");
        CONDITIONS.put("WORN", "Worn");
        CONDITIONS.put("DAMAGED", "Damaged");
        CONDITIONS.put("MISSING", "Missing");
    }

    private static final java.math.BigDecimal READING_MAX = new java.math.BigDecimal("99999999");
    private static final int NOTE_MAX = 500;

    /** Days to inspect the Rooms a run left out. */
    private static final int FOLLOW_UP_DAYS = 3;

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final Inventory inventory;
    private final TermCatalog terms;
    private final ChecklistService checklists;
    private final RequestStore requests;
    private final Billing billing;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;
    private final Clock clock;
    private final RequestAudience audience;
    private final InspectionRunStore store;
    private final MaintenanceLevels levels;

    public InspectionRunService(JdbcClient jdbc, CurrentUser currentUser, UserDirectory users, Inventory inventory,
            TermCatalog terms, ChecklistService checklists, RequestStore requests, Billing billing,
            ApplicationEventPublisher events, AuditLog audit, Clock clock, RequestAudience audience,
            InspectionRunStore store, MaintenanceLevels levels) {
        this.levels = levels;
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.users = users;
        this.inventory = inventory;
        this.terms = terms;
        this.checklists = checklists;
        this.requests = requests;
        this.billing = billing;
        this.events = events;
        this.audit = audit;
        this.clock = clock;
        this.audience = audience;
        this.store = store;
    }

    /** Results of the Room's items; a Room is done once every item is Pass or Fail. */
    @Transactional
    public Saved saveRoom(String id, String roomCode, List<Result> input) {
        return saveRoom(id, roomCode, input, null);
    }

    /**
     * Results of the Room's items and, optionally, its meters; a Room is done once every item is answered (and, in a
     * pre-arrival inspection, its meters are read). A Missing item with {@code restock} plans a spare from the
     * Block store; without a spare (or without restock) it becomes a Maintenance Request like a Damaged one.
     */
    @Transactional
    public Saved saveRoom(String id, String roomCode, List<Result> input, Meters meters) {
        AuthenticatedUser me = currentUser.require(Permission.PROCESS_MAINTENANCE);
        Run run = store.run(id, true);
        store.open(run);
        RoomRow room = store.room(run, roomCode);
        if (!room.status().equals("PENDING")) {
            throw ApiException.conflict("ROOM_DONE", "This Room is already "
                    + (room.status().equals("INSPECTED") ? "inspected." : "marked not reachable."));
        }
        Map<Long, ChecklistService.VersionItem> items = new LinkedHashMap<>();
        checklists.items(List.of(run.checklistId())).getOrDefault(run.checklistId(), List.of())
                .forEach(i -> items.put(i.id(), i));
        Map<String, RoomCheck> checks = new LinkedHashMap<>();
        store.roomChecks(room.roomId(), store.preArrival(run),
                store.checkResults(List.of(room.id())).getOrDefault(room.id(), List.of()))
                .forEach(c -> checks.put(c.id(), c));
        Map<Long, Choice> chosen = new LinkedHashMap<>();
        Map<String, Choice> chosenChecks = new LinkedHashMap<>();
        for (Result r : input == null ? List.<Result>of() : input) {
            if (r != null && r.itemId() != null && checks.containsKey(r.itemId().trim())) {
                chosenChecks.put(r.itemId().trim(), choice(r));
                continue;
            }
            Long itemId = r == null ? null : InspectionScheduleService.parse(r.itemId()).orElse(null);
            String result = r == null || r.result() == null ? null : InspectionRunStore.RESULTS.entrySet().stream()
                    .filter(e -> e.getValue().equalsIgnoreCase(r.result().trim()) || e.getKey().equalsIgnoreCase(r.result().trim()))
                    .map(Map.Entry::getKey).findFirst().orElse(null);
            if (itemId == null || !items.containsKey(itemId) || result == null) {
                throw FieldErrors.single("results", "Send Pass, Fail or Not checked for items of this checklist.");
            }
            String note = r.note() == null || r.note().isBlank() ? null : r.note().trim();
            if (note != null && note.length() > NOTE_MAX) {
                throw FieldErrors.single("results", "Keep each note under " + NOTE_MAX + " characters.");
            }
            chosen.put(itemId, new Choice(result, note, null, false, null));
        }
        Meters read = meters(room, meters);
        Map<Long, Stored> before = store.results(List.of(room.id())).getOrDefault(room.id(), List.of()).stream()
                .collect(Collectors.toMap(Stored::itemId, s -> s));
        boolean createRequests = run.scheduleId() == null || jdbc.sql(
                "SELECT create_requests FROM mnt_inspection_schedule WHERE id = :id").param("id", run.scheduleId())
                .query(Boolean.class).optional().orElse(true);
        Inventory.BedSlot info = store.roomInfo(run.buildingId()).get(room.roomId());
        Instant now = Instant.now(clock);
        List<String> created = new ArrayList<>();
        for (Map.Entry<Long, Choice> e : chosen.entrySet()) {
            ChecklistService.VersionItem item = items.get(e.getKey());
            String result = e.getValue().result();
            String note = e.getValue().note();
            Long requestId = before.containsKey(item.id()) ? before.get(item.id()).requestId() : null;
            if (result.equals("FAIL") && requestId == null && createRequests && info != null) {
                NewRequest request = createRequest(run, info, item, note, me.userId(), inspector(me, run), now);
                requestId = request.id();
                created.add(request.code());
            }
            jdbc.sql("""
                    INSERT INTO mnt_inspection_result (inspection_room_id, item_id, result, note, created_request_id)
                    VALUES (:room, :item, :result, :note, :request)
                    ON CONFLICT (inspection_room_id, item_id) DO UPDATE SET result = EXCLUDED.result,
                           note = EXCLUDED.note, created_request_id = EXCLUDED.created_request_id
                    """).param("room", room.id()).param("item", item.id()).param("result", result).param("note", note)
                    .param("request", requestId).update();
        }
        Map<String, StoredCheck> checksBefore = store.checkResults(List.of(room.id())).getOrDefault(room.id(), List.of())
                .stream().collect(Collectors.toMap(c -> InspectionRunStore.checkId(c.key()), c -> c));
        Map<Long, Inventory.FurnitureLine> lines = new HashMap<>();
        inventory.furnitureLines(room.roomId()).forEach(l -> lines.put(l.id(), l));
        String runCode = InspectionScheduleService.code(run.id());
        for (Map.Entry<String, Choice> e : chosenChecks.entrySet()) {
            RoomCheck check = checks.get(e.getKey());
            Choice choice = e.getValue();
            String result = choice.result();
            String note = choice.note();
            StoredCheck previous = checksBefore.get(check.id());
            if (previous != null && previous.spareItemId() != null) {
                continue; // already replaced by a spare from the store: the item left the Room, its answer stays
            }
            Long requestId = previous != null ? previous.requestId() : null;
            boolean handled = previous != null && Objects.equals(previous.condition(), choice.condition());
            boolean furniture = check.kind().equals("furniture");
            Long itemId = furniture ? Long.parseLong(check.id().substring("furniture-".length())) : null;
            // Damaged or Missing with "take a spare" (user decision 01/12/2026): the spare Staff chose from the Block
            // store replaces the item at once; the item still gets its Maintenance Request, which says so.
            Inventory.Spare spare = null;
            if (furniture && choice.restock() && !handled
                    && ("MISSING".equals(choice.condition()) || "DAMAGED".equals(choice.condition()))) {
                Inventory.FurnitureLine line = lines.get(itemId);
                List<Inventory.Spare> free = line == null ? List.of() : inventory.spares(room.roomId(), line.typeId());
                if (choice.spareId() != null) {
                    spare = free.stream().filter(s -> s.id() == choice.spareId()).findFirst()
                            .orElseThrow(() -> ApiException.conflict("SPARE_NOT_AVAILABLE",
                                    "This spare is no longer free in the Block store. Choose another one."));
                } else if (!free.isEmpty()) {
                    spare = free.getFirst();
                }
                if (spare != null) {
                    String swap = "Replaced by " + spare.assetCode() + " from the Block " + spare.block() + " store";
                    note = note == null ? swap : note + " · " + swap;
                }
            }
            // Worn ("partly damaged") opens a repair too (user decision 27/11/2026): the item stays a pass, and once the
            // request is done the report shows it Good like a repaired Damaged item (ReportOneRepairs).
            boolean needsRepair = result.equals("FAIL") || "WORN".equals(choice.condition());
            if (needsRepair && requestId == null && !handled && createRequests && info != null && furniture) {
                Inventory.FurnitureLine found = lines.get(itemId);
                NewRequest request = furnitureRequest(run, info, check, found == null ? null : found.typeId(), note,
                        choice.condition(), me.userId(), inspector(me, run), now);
                requestId = request.id();
                created.add(request.code());
            }
            String requestCode = requestId == null ? null : jdbc.sql("SELECT code FROM mnt_request WHERE id = :id")
                    .param("id", requestId).query(String.class).single();
            saveCheck(room.id(), checkKey(check.id()), result, note, requestId, choice.condition(),
                    spare == null ? null : spare.id());
            // Published when the condition changes, so saving a Room again adds no duplicate history (BE-OPS-16).
            boolean sameCondition = previous != null && Objects.equals(previous.condition(), choice.condition());
            if (furniture && choice.condition() != null && !sameCondition) {
                events.publishEvent(new vn.fpt.campusstay.event.FurnitureDamaged(itemId, choice.condition(),
                        "Inspection " + runCode + (note == null || note.isBlank() ? "" : ": " + note),
                        me.userId()));
            }
            if (spare != null) {
                String reason = "Inspection " + runCode + (requestCode == null ? "" : " · " + requestCode);
                inventory.replaceFromStore(room.roomId(), itemId, spare.id(), reason, me.userId());
                // The spare is checked in the same visit: it arrives Good, and the Room shows it in the item's place.
                saveCheck(room.id(), "FURNITURE:" + spare.id(), "PASS",
                        "Taken from the Block " + spare.block() + " store for " + check.assetCode(), null, "GOOD", null);
            }
        }
        if (read != null) {
            jdbc.sql("""
                    UPDATE mnt_inspection_room SET electricity = :e, water = :w, meter_replaced = :replaced,
                           inspected_by = :by WHERE id = :id
                    """).param("e", read.electricity()).param("w", read.water())
                    .param("replaced", Boolean.TRUE.equals(read.replaced())).param("by", me.userId())
                    .param("id", room.id()).update();
        }
        boolean metersRead = read != null || room.meters() != null;
        Map<Long, String> after = new HashMap<>();
        store.results(List.of(room.id())).getOrDefault(room.id(), List.of()).forEach(s -> after.put(s.itemId(), s.result()));
        Map<String, String> checksAfter = new HashMap<>();
        store.checkResults(List.of(room.id())).getOrDefault(room.id(), List.of())
                .forEach(c -> checksAfter.put(InspectionRunStore.checkId(c.key()), c.result()));
        boolean requireRoomChecks = store.preArrival(run) || !chosenChecks.isEmpty() || !checksAfter.isEmpty();
        boolean done = items.keySet().stream().allMatch(i -> after.containsKey(i) && !after.get(i).equals("NOT_CHECKED"))
                && (!requireRoomChecks || checks.keySet().stream()
                        .allMatch(k -> checksAfter.containsKey(k) && !checksAfter.get(k).equals("NOT_CHECKED")))
                && (metersRead || !store.preArrival(run));
        if (done) {
            jdbc.sql("""
                    UPDATE mnt_inspection_room SET status = 'INSPECTED', inspected_at = :now,
                           inspected_by = coalesce(inspected_by, :by) WHERE id = :id
                    """).param("now", Timestamp.from(now)).param("by", me.userId()).param("id", room.id()).update();
        }
        started(run);
        return new Saved(created);
    }

    /**
     * The free items of the Block store that can replace a furniture item of a Room of the run ({@code itemId}
     * "furniture-<id>"): same type, In store, no planned move; Good ones first.
     */
    @Transactional(readOnly = true)
    public SparesPage spares(String id, String roomCode, String itemId) {
        currentUser.require(Permission.PROCESS_MAINTENANCE);
        Run run = store.run(id, false);
        RoomRow room = store.room(run, roomCode);
        String value = itemId == null ? "" : itemId.trim();
        long item = value.startsWith("furniture-")
                ? InspectionScheduleService.parse(value.substring("furniture-".length()))
                        .orElseThrow(() -> FieldErrors.single("itemId", "Choose a furniture item of this Room."))
                : -1;
        Inventory.FurnitureLine line = inventory.furnitureLines(room.roomId()).stream().filter(l -> l.id() == item)
                .findFirst().orElseThrow(() -> FieldErrors.single("itemId", "Choose a furniture item of this Room."));
        return new SparesPage(inventory.spares(room.roomId(), line.typeId()).stream()
                .map(s -> new SpareView(String.valueOf(s.id()), s.assetCode(), s.type(), s.typeVi(),
                        s.condition() == null ? null : CONDITIONS.getOrDefault(s.condition(), s.condition()), s.note(),
                        s.block()))
                .toList());
    }

    @Transactional
    public void unreachable(String id, String roomCode) {
        currentUser.require(Permission.PROCESS_MAINTENANCE);
        Run run = store.run(id, true);
        store.open(run);
        RoomRow room = store.room(run, roomCode);
        if (room.status().equals("INSPECTED")) {
            throw ApiException.conflict("ROOM_DONE", "This Room is already inspected.");
        }
        jdbc.sql("UPDATE mnt_inspection_room SET status = 'UNREACHABLE', inspected_at = :now WHERE id = :id")
                .param("now", Timestamp.from(Instant.now(clock))).param("id", room.id()).update();
        started(run);
    }

    /** Sends the results to the Block Manager; Rooms not visited stay as they are. */
    @Transactional
    public void submit(String id) {
        submit(id, false);
    }

    /**
     * Sends the results; {@code confirmed}: the inspector reviewed them and commits to them. The Audit Log keeps the
     * commitment and how many Rooms were left unfinished.
     */
    @Transactional
    public void submit(String id, boolean confirmed) {
        currentUser.require(Permission.PROCESS_MAINTENANCE);
        Run run = store.run(id, true);
        store.open(run);
        List<RoomRow> rows = store.roomRows(run.id());
        long inspected = rows.stream().filter(r -> r.status().equals("INSPECTED")).count();
        long unfinished = rows.stream().filter(r -> r.status().equals("PENDING")).count();
        if (unfinished > 0 && !confirmed) { // BE-OPS-16: the commitment the Audit Log records is asked for
            throw ApiException.conflict("SUBMIT_NOT_CONFIRMED",
                    "Some Rooms are not finished. Confirm to send the results anyway.");
        }
        jdbc.sql("UPDATE mnt_inspection_run SET status = 'SUBMITTED', submitted_at = :now WHERE id = :id")
                .param("now", Timestamp.from(Instant.now(clock))).param("id", run.id()).update();
        audit.record("INSPECTION_SUBMITTED", unfinished > 0 ? AuditLog.Tone.WARNING : AuditLog.Tone.SUCCESS,
                "Inspection run", run.id(), InspectionScheduleService.code(run.id()),
                Map.of("inspected", inspected, "unfinished", unfinished, "confirmed", confirmed));
        followUp(run, rows.stream().filter(r -> !r.status().equals("INSPECTED")).map(RoomRow::roomId).toList());
    }

    /** The Rooms left out become one more run of the same inspector (R13); a follow-up is never followed up itself. */
    private void followUp(Run run, List<Long> rooms) {
        boolean again = jdbc.sql("SELECT follow_up_of IS NOT NULL FROM mnt_inspection_run WHERE id = :id")
                .param("id", run.id()).query(Boolean.class).single();
        if (rooms.isEmpty() || again) {
            return;
        }
        Instant now = Instant.now(clock);
        LocalDate today = LocalDate.ofInstant(now, TimeConfig.CAMPUS_ZONE);
        Instant dueAt = today.plusDays(FOLLOW_UP_DAYS + 1L).atStartOfDay(TimeConfig.CAMPUS_ZONE).toInstant();
        long id = jdbc.sql("""
                INSERT INTO mnt_inspection_run (schedule_id, building_id, checklist_id, run_date, due_at, inspector_id,
                                                follow_up_of, created_at)
                SELECT schedule_id, building_id, checklist_id, :day, :due, inspector_id, id, :now
                FROM mnt_inspection_run WHERE id = :run RETURNING id
                """).param("day", today).param("due", Timestamp.from(dueAt)).param("now", Timestamp.from(now))
                .param("run", run.id()).query(Long.class).single();
        rooms.forEach(room -> jdbc.sql("INSERT INTO mnt_inspection_room (run_id, room_id) VALUES (:run, :room)")
                .param("run", id).param("room", room).update());
        if (run.inspectorId() != null) {
            events.publishEvent(new vn.fpt.campusstay.event.InspectionAssigned(run.inspectorId(),
                    "Rooms left from " + InspectionScheduleService.code(run.id()), InspectionScheduleService.code(id), dueAt));
        }
    }

    /** A Room saved or marked not reachable by mistake opens again until the run is sent (FU1). */
    @Transactional
    public void reopenRoom(String id, String roomCode) {
        currentUser.require(Permission.PROCESS_MAINTENANCE);
        Run run = store.run(id, true);
        store.open(run);
        RoomRow room = store.room(run, roomCode);
        if (room.status().equals("PENDING")) {
            throw ApiException.conflict("ROOM_OPEN", "This Room is still open.");
        }
        jdbc.sql("UPDATE mnt_inspection_room SET status = 'PENDING', inspected_at = NULL WHERE id = :id")
                .param("id", room.id()).update();
        audit.record("INSPECTION_ROOM_REOPENED", AuditLog.Tone.INFO, "Inspection run", run.id(),
                InspectionScheduleService.code(run.id()) + " · " + roomCode.trim(), null);
    }

    private static String checkKey(String checkId) {
        return checkId.equals("people") ? "PEOPLE" : "FURNITURE:" + checkId.substring("furniture-".length());
    }

    /**
     * A Room check's answer. A furniture check may send a condition instead of a result: Good and Worn pass, Damaged
     * and Missing fail; a result alone keeps its meaning (Pass is Good, Fail is Damaged).
     */
    private static Choice choice(Result r) {
        String condition = r.condition() == null || r.condition().isBlank() ? null
                : CONDITIONS.entrySet().stream()
                        .filter(e -> e.getValue().equalsIgnoreCase(r.condition().trim())
                                || e.getKey().equalsIgnoreCase(r.condition().trim()))
                        .map(Map.Entry::getKey).findFirst()
                        .orElseThrow(() -> FieldErrors.single("results", "Choose Good, Worn, Damaged or Missing."));
        boolean furniture = r.itemId() != null && r.itemId().trim().startsWith("furniture-");
        if (condition != null && !furniture) {
            throw FieldErrors.single("results", "Only furniture items take a condition.");
        }
        String result = condition != null ? (condition.equals("GOOD") || condition.equals("WORN") ? "PASS" : "FAIL")
                : r.result() == null ? null : InspectionRunStore.RESULTS.entrySet().stream()
                        .filter(e -> e.getValue().equalsIgnoreCase(r.result().trim())
                                || e.getKey().equalsIgnoreCase(r.result().trim()))
                        .map(Map.Entry::getKey).findFirst().orElse(null);
        if (result == null) {
            throw FieldErrors.single("results", "Send Pass, Fail or Not checked for items of this checklist.");
        }
        if (condition == null && furniture) {
            condition = switch (result) {
                case "PASS" -> "GOOD";
                case "FAIL" -> "DAMAGED";
                default -> null;
            };
        }
        String note = r.note() == null || r.note().isBlank() ? null : r.note().trim();
        if (note != null && note.length() > NOTE_MAX) {
            throw FieldErrors.single("results", "Keep each note under " + NOTE_MAX + " characters.");
        }
        Long spareId = null;
        if (r.spareId() != null && !r.spareId().isBlank()) {
            spareId = InspectionScheduleService.parse(r.spareId().trim())
                    .orElseThrow(() -> FieldErrors.single("results", "Choose a spare from the Block store."));
        }
        return new Choice(result, note, condition, Boolean.TRUE.equals(r.restock()), spareId);
    }

    private void saveCheck(long inspectionRoomId, String key, String result, String note, Long requestId,
            String condition, Long spareItemId) {
        jdbc.sql("""
                INSERT INTO mnt_inspection_room_check (inspection_room_id, check_key, result, note, created_request_id,
                                                       condition, spare_item_id)
                VALUES (:room, :key, :result, :note, :request, :condition, :spare)
                ON CONFLICT (inspection_room_id, check_key) DO UPDATE SET result = EXCLUDED.result,
                       note = EXCLUDED.note, created_request_id = EXCLUDED.created_request_id,
                       condition = EXCLUDED.condition, spare_item_id = EXCLUDED.spare_item_id
                """).param("room", inspectionRoomId).param("key", key).param("result", result)
                .param("note", note == null || note.length() <= NOTE_MAX ? note : note.substring(0, NOTE_MAX))
                .param("request", requestId).param("condition", condition).param("spare", spareItemId).update();
    }

    /**
     * Checks the meters sent: both readings, not negative, and not lower than the Room's latest reading unless the
     * meter was replaced. @return null when none were sent
     */
    private Meters meters(RoomRow room, Meters meters) {
        if (meters == null || meters.electricity() == null && meters.water() == null) {
            return null;
        }
        FieldErrors errors = new FieldErrors();
        errors.check(meters.electricity() != null && meters.electricity().signum() >= 0, "electricity",
                "Enter the electricity reading (kWh).");
        errors.check(meters.water() != null && meters.water().signum() >= 0, "water", "Enter the water reading (m³).");
        errors.throwIfAny();
        errors.check(meters.electricity().compareTo(READING_MAX) <= 0, "electricity", "Enter a valid reading.");
        errors.check(meters.water().compareTo(READING_MAX) <= 0, "water", "Enter a valid reading.");
        errors.throwIfAny();
        if (!Boolean.TRUE.equals(meters.replaced())) {
            java.time.format.DateTimeFormatter dayFmt = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy");
            billing.lastReading(room.roomId()).ifPresent(last -> {
                String day = last.date() == null ? "" : dayFmt.format(last.date());
                errors.check(meters.electricity().compareTo(last.electricity()) >= 0, "electricity",
                        "The reading is lower than the last one (" + last.electricity().toPlainString() + " kWh on "
                                + day + "). Tick \"Meter replaced\" if it is a new meter.");
                errors.check(meters.water().compareTo(last.water()) >= 0, "water",
                        "The reading is lower than the last one (" + last.water().toPlainString() + " m³ on "
                                + day + "). Tick \"Meter replaced\" if it is a new meter.");
            });
            errors.throwIfAny();
            billing.readingProblem(room.roomId(), meters.electricity(), meters.water()).ifPresent(message -> {
                throw FieldErrors.single(message.contains(" m³ ") ? "water" : "electricity", message);
            });
        }
        return meters;
    }

    /** A furniture item failed: a Furniture Maintenance Request naming it, whose history the item keeps. */
    private Long currentTermId() {
        List<TermSummary> published = terms.publishedTerms();
        return published.stream().filter(TermSummary::current).findFirst()
                .or(() -> published.stream().reduce((a, b) -> b))
                .map(TermSummary::id).orElse(null);
    }

    private NewRequest furnitureRequest(Run run, Inventory.BedSlot room, RoomCheck check, Long typeId, String note,
            String condition, long reporter, Long assignee, Instant now) {
        // Admin › Maintenance levels: the rule for the item's type and condition, urgent when that level is.
        String priority = levels.priorityForFurniture(typeId, condition);
        String urgency = levels.urgencyOf(priority);
        String code = InspectionScheduleService.code(run.id());
        long itemId = Long.parseLong(check.id().substring("furniture-".length()));
        // A Missing ("completely damaged") item says so (user decision 01/12/2026), the others need a repair.
        String title = check.type() + " " + check.assetCode()
                + ("MISSING".equals(condition) ? " is missing" : " needs a repair");
        NewRequest row = jdbc.sql("""
                WITH next AS (SELECT nextval(pg_get_serial_sequence('mnt_request', 'id')) AS id)
                INSERT INTO mnt_request (id, code, term_id, room_id, building_id, room_code, reporter_id, source, title,
                                         description, category, location, urgency, priority, staff_may_enter,
                                         reported_at, furniture_item_id, assignee_id, status, rule_condition)
                OVERRIDING SYSTEM VALUE
                SELECT id, 'MR-' || lpad(id::text, greatest(6, length(id::text)), '0'), :term, :room, :building, :roomCode,
                       :reporter, 'INSPECTION', :title, :description, 'FURNITURE', 'ROOM', :urgency, :priority, TRUE, :now,
                       :item, :assignee, CASE WHEN :assignee::bigint IS NULL THEN 'SUBMITTED' ELSE 'ASSIGNED' END,
                       :ruleCondition
                FROM next
                RETURNING id, code
                """)
                .param("term", currentTermId())
                .param("room", room.roomId()).param("building", room.buildingId()).param("roomCode", room.roomCode())
                .param("reporter", reporter).param("title", title.length() > 150 ? title.substring(0, 150) : title)
                .param("description", note != null ? note : "Failed in inspection " + code + ".")
                .param("now", Timestamp.from(now)).param("item", itemId).param("assignee", assignee)
                .param("urgency", urgency).param("priority", priority)
                .param("ruleCondition", MaintenanceLevels.ruleCondition(condition))
                .query((rs, i) -> new NewRequest(rs.getLong("id"), rs.getString("code"))).single();
        requests.event(row.id(), reporter, "STAFF", "Created from inspection " + code, null, false, now);
        assignedToInspector(row.id(), assignee, now);
        tellResidents(row, room, title, assignee, code);
        events.publishEvent(new MaintenanceReported(row.id(), row.code(), room.buildingId(), "FURNITURE", urgency));
        events.publishEvent(new FurnitureRepairLogged(itemId, row.code(), title, "Reported", reporter));
        return row;
    }

    private NewRequest createRequest(Run run, Inventory.BedSlot room, ChecklistService.VersionItem item, String note,
            long reporter, Long assignee, Instant now) {
        // Admin › Maintenance levels: the severity's priority, urgent when that level is.
        String priority = levels.priorityForSeverity(item.severity());
        String urgency = levels.urgencyOf(priority);
        String code = InspectionScheduleService.code(run.id());
        NewRequest row = jdbc.sql("""
                WITH next AS (SELECT nextval(pg_get_serial_sequence('mnt_request', 'id')) AS id)
                INSERT INTO mnt_request (id, code, term_id, room_id, building_id, room_code, reporter_id, source, title,
                                         description, category, location, urgency, priority, staff_may_enter,
                                         reported_at, assignee_id, status, rule_severity)
                OVERRIDING SYSTEM VALUE
                SELECT id, 'MR-' || lpad(id::text, greatest(6, length(id::text)), '0'), :term, :room, :building, :roomCode,
                       :reporter, 'INSPECTION', :title, :description, :category, 'ROOM', :urgency, :priority, TRUE, :now,
                       :assignee, CASE WHEN :assignee::bigint IS NULL THEN 'SUBMITTED' ELSE 'ASSIGNED' END,
                       :ruleSeverity
                FROM next
                RETURNING id, code
                """)
                .param("term", currentTermId())
                .param("room", room.roomId()).param("building", room.buildingId()).param("roomCode", room.roomCode())
                .param("reporter", reporter).param("title", item.label().length() > 150 ? item.label().substring(0, 150)
                        : item.label())
                .param("description", note != null ? note : "Failed in inspection " + code + ".")
                .param("category", item.category()).param("urgency", urgency)
                .param("priority", priority).param("now", Timestamp.from(now))
                .param("assignee", assignee).param("ruleSeverity", item.severity())
                .query((rs, i) -> new NewRequest(rs.getLong("id"), rs.getString("code"))).single();
        requests.event(row.id(), reporter, "STAFF", "Created from inspection " + code, null, false, now);
        assignedToInspector(row.id(), assignee, now);
        tellResidents(row, room, item.label(), assignee, code);
        events.publishEvent(new MaintenanceReported(row.id(), row.code(), room.buildingId(), item.category(),
                urgency));
        return row;
    }

    /** The students living in the Room hear that a repair was opened there: Staff will come into their Room. */
    private void tellResidents(NewRequest row, Inventory.BedSlot room, String title, Long assignee, String code) {
        audience.notify(row.id(), row.code(), title.length() > 150 ? title.substring(0, 150) : title,
                audience.residentsOf(room.roomId()), RequestStore.statusLabel(assignee == null ? "SUBMITTED" : "ASSIGNED"),
                "Created from inspection " + code);
    }

    /**
     * Who a request the inspection creates goes to: the Staff member who inspected the Room does the repair (the
     * Block's routing rule is not asked). When a Manager records it, the run's inspector does (user decision
     * 03/12/2026: report 1's codes go to the Staff member of the inspection); a run with none is left to routing.
     */
    private static Long inspector(AuthenticatedUser me, Run run) {
        return me.role() == Role.STAFF ? me.userId() : run.inspectorId();
    }

    private void assignedToInspector(long requestId, Long assignee, Instant now) {
        if (assignee != null) {
            requests.event(requestId, null, null, "Assigned to " + users.displayNames(List.of(assignee)).get(assignee)
                    + " (inspector)", null, false, now);
        }
    }

    private void started(Run run) {
        if (run.status().equals("SCHEDULED")) {
            jdbc.sql("UPDATE mnt_inspection_run SET status = 'IN_PROGRESS' WHERE id = :id").param("id", run.id()).update();
        }
    }
}
