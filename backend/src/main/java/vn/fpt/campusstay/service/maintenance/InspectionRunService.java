package vn.fpt.campusstay.service.maintenance;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.BlockScope;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.security.Role;
import vn.fpt.campusstay.service.auth.BlockDirectory;
import vn.fpt.campusstay.service.auth.UserDirectory;
import vn.fpt.campusstay.common.file.FileLinks;
import vn.fpt.campusstay.common.file.FileStore;
import vn.fpt.campusstay.service.setting.Parameters;
import vn.fpt.campusstay.dto.setting.TermSummary;
import vn.fpt.campusstay.event.FurnitureRepairLogged;
import vn.fpt.campusstay.service.assignment.Residences;
import vn.fpt.campusstay.service.setting.Catalog;
import vn.fpt.campusstay.service.setting.TermCatalog;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.event.MaintenanceReported;
import vn.fpt.campusstay.common.audit.AuditLog;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.dto.PageQuery;
import vn.fpt.campusstay.repository.maintenance.RequestStore;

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
     * @param status Open (Staff fill it in) or Submitted (read only); {@code mine}: assigned to the user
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
     * @param restock   for a Missing item: plan a spare of its type from the Block store
     */
    public record Result(String itemId, String result, String note, String condition, Boolean restock) {

        public Result(String itemId, String result, String note) {
            this(itemId, result, note, null, null);
        }
    }

    /**
     * A check of the Room itself, answered like a checklist item ({@link Result#itemId()} = {@code id}).
     *
     * @param id       {@code people}, or {@code furniture-<item id>}
     * @param kind     {@code people} or {@code furniture}
     * @param expected for {@code people}: the residents the Room has now
     * @param bed      for a personal item: the label of its Bed; null for a shared item
     */
    public record RoomCheck(String id, String kind, Integer expected, String assetCode, String type, String typeVi,
            String bed) {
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

    private record Run(long id, Long scheduleId, long buildingId, long checklistId, LocalDate date, Instant dueAt,
            Long inspectorId, String status) {
    }

    private record RoomRow(long id, long roomId, String status, Meters meters) {
    }

    private record Stored(long itemId, String result, String note, Long requestId) {
    }

    private record NewRequest(long id, String code) {
    }

    private record Choice(String result, String note, String condition, boolean restock) {
    }

    private static final Map<String, String> RESULTS = Map.of("PASS", "Pass", "FAIL", "Fail", "NOT_CHECKED", "Not checked");
    /** Furniture conditions (V75): Good and Worn pass, Damaged and Missing fail. */
    static final Map<String, String> CONDITIONS = new LinkedHashMap<>();

    static {
        CONDITIONS.put("GOOD", "Good");
        CONDITIONS.put("WORN", "Worn");
        CONDITIONS.put("DAMAGED", "Damaged");
        CONDITIONS.put("MISSING", "Missing");
    }
    /** Priority of the Maintenance Request a failed item creates, by the item's severity. */
    private static final Map<String, String> PRIORITY = Map.of("CRITICAL", "HIGH", "MAJOR", "MEDIUM", "MINOR", "LOW",
            "TRIVIAL", "LOW");
    private static final int NOTE_MAX = 500;

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final BlockScope blockScope;
    private final UserDirectory users;
    private final Inventory inventory;
    private final Catalog catalog;
    private final TermCatalog terms;
    private final Residences residences;
    private final ChecklistService checklists;
    private final RequestStore requests;
    private final Billing billing;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;
    private final Clock clock;
    private final BlockDirectory blockCodes;
    private final FileStore files;
    private final FileLinks links;
    private final Parameters parameters;
    private final RequestAudience audience;

    public InspectionRunService(JdbcClient jdbc, CurrentUser currentUser, BlockScope blockScope, UserDirectory users,
            Inventory inventory, Catalog catalog, TermCatalog terms, Residences residences, ChecklistService checklists,
            RequestStore requests, Billing billing, ApplicationEventPublisher events, AuditLog audit, Clock clock,
            BlockDirectory blockCodes, FileStore files, FileLinks links, Parameters parameters, RequestAudience audience) {
        this.audience = audience;
        this.blockCodes = blockCodes;
        this.files = files;
        this.links = links;
        this.parameters = parameters;
        this.billing = billing;
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.blockScope = blockScope;
        this.users = users;
        this.inventory = inventory;
        this.catalog = catalog;
        this.terms = terms;
        this.residences = residences;
        this.checklists = checklists;
        this.requests = requests;
        this.events = events;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * The oldest run started and not submitted in the Blocks, the user's own first; null when there is none.
     * Runs belong to a Block, not to a Term, so {@code termId} does not filter them.
     */
    @Transactional(readOnly = true)
    public Current current(String block) {
        AuthenticatedUser me = currentUser.require(Permission.PROCESS_MAINTENANCE);
        Set<Long> buildings = blockScope.resolve(block).ids();
        LocalDate today = LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE));
        boolean staffOnly = me.role() == Role.STAFF;
        Optional<Run> run = jdbc.sql("""
                SELECT r.* FROM mnt_inspection_run r
                LEFT JOIN mnt_inspection_schedule s ON s.id = r.schedule_id
                WHERE r.building_id IN (:b) AND r.status <> 'SUBMITTED' AND r.run_date <= :today
                  AND (:staffOnly = FALSE OR r.inspector_id = :me OR r.inspector_id IS NULL)
                ORDER BY (s.kind = 'PRE_ARRIVAL' OR s.scope = 'INCOMING') DESC,
                         (r.inspector_id = :me) DESC NULLS LAST, r.run_date, r.id
                LIMIT 1
                """).param("b", List.copyOf(buildings)).param("today", today).param("me", me.userId())
                .param("staffOnly", staffOnly)
                .query((rs, i) -> run(rs)).optional();
        return new Current(run.map(this::view).orElse(null));
    }

    @Transactional(readOnly = true)
    public RoomsPage rooms(String id, PageQuery page) {
        currentUser.require(Permission.PROCESS_MAINTENANCE);
        Run run = run(id, false);
        Map<Long, Inventory.BedSlot> roomInfo = roomInfo(run.buildingId());
        List<RoomRow> rows = roomRows(run.id()).stream()
                .sorted(Comparator.comparing((RoomRow r) -> "INSPECTED".equals(r.status()) || "UNREACHABLE".equals(r.status()))
                        .thenComparing(r -> roomInfo.containsKey(r.roomId()) ? roomInfo.get(r.roomId()).roomCode() : ""))
                .toList();
        Map<Long, List<Stored>> results = results(rows.stream().map(RoomRow::id).toList());
        Map<Long, List<StoredCheck>> checkResults = checkResults(rows.stream().map(RoomRow::id).toList());
        Map<Long, String> types = catalog.roomTypes().stream()
                .collect(Collectors.toMap(Catalog.RoomTypeInfo::id, Catalog.RoomTypeInfo::name));
        Map<Long, String> classes = catalog.roomClasses().stream()
                .collect(Collectors.toMap(Catalog.RoomClassInfo::id, Catalog.RoomClassInfo::name));
        boolean preArrival = preArrival(run);
        Map<Long, List<Photo>> photos = photos(rows.stream().map(RoomRow::id).toList());
        Map<Long, Instant> inspectedAt = new HashMap<>();
        jdbc.sql("SELECT id, inspected_at FROM mnt_inspection_room WHERE run_id = :run AND inspected_at IS NOT NULL")
                .param("run", run.id())
                .query((rs, i) -> Map.entry(rs.getLong("id"), rs.getTimestamp("inspected_at").toInstant()))
                .list().forEach(e -> inspectedAt.put(e.getKey(), e.getValue()));
        Set<Long> requestIds = new java.util.HashSet<>();
        results.values().stream().flatMap(List::stream).map(Stored::requestId).filter(Objects::nonNull)
                .forEach(requestIds::add);
        checkResults.values().stream().flatMap(List::stream).map(StoredCheck::requestId).filter(Objects::nonNull)
                .forEach(requestIds::add);
        Map<Long, String> requestCodes = requestIds.isEmpty() ? Map.of()
                : jdbc.sql("SELECT id, code FROM mnt_request WHERE id IN (:ids)")
                        .param("ids", List.copyOf(requestIds))
                        .query((rs, i) -> Map.entry(rs.getLong("id"), rs.getString("code")))
                        .list().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        List<RoomItem> items = rows.stream().skip(page.offset()).limit(page.limit()).map(r -> {
            Inventory.BedSlot info = roomInfo.get(r.roomId());
            List<Stored> stored = results.getOrDefault(r.id(), List.of());
            List<StoredCheck> answered = checkResults.getOrDefault(r.id(), List.of());
            List<Result> all = new ArrayList<>(stored.stream()
                    .map(s -> new Result(String.valueOf(s.itemId()), RESULTS.get(s.result()), s.note())).toList());
            answered.forEach(c -> all.add(new Result(checkId(c.key()), RESULTS.get(c.result()), c.note(),
                    c.condition() == null ? null : CONDITIONS.get(c.condition()), null)));
            PreviousMeters previousMeters = billing.lastReading(r.roomId())
                    .map(m -> new PreviousMeters(m.electricity(), m.water(), m.date())).orElse(null);
            List<String> roomRequests = new java.util.LinkedHashSet<String>() {{
                stored.stream().map(Stored::requestId).filter(Objects::nonNull).map(requestCodes::get)
                        .filter(Objects::nonNull).forEach(this::add);
                answered.stream().map(StoredCheck::requestId).filter(Objects::nonNull).map(requestCodes::get)
                        .filter(Objects::nonNull).forEach(this::add);
            }}.stream().toList();
            return new RoomItem(info == null ? null : info.roomCode(), info == null ? null : types.get(info.roomTypeId()),
                    info == null ? null : classes.get(info.roomClassId()),
                    status(r, stored.stream().anyMatch(s -> !s.result().equals("NOT_CHECKED"))
                            || answered.stream().anyMatch(c -> !c.result().equals("NOT_CHECKED"))),
                    all, checks(r.roomId(), preArrival), r.meters(), preArrival, previousMeters,
                    photos.getOrDefault(r.id(), List.of()), inspectedAt.get(r.id()), roomRequests);
        }).toList();
        return new RoomsPage(items, rows.size());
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
        Run run = run(id, true);
        open(run);
        RoomRow room = room(run, roomCode);
        if (!room.status().equals("PENDING")) {
            throw ApiException.conflict("ROOM_DONE", "This Room is already "
                    + (room.status().equals("INSPECTED") ? "inspected." : "marked not reachable."));
        }
        Map<Long, ChecklistService.VersionItem> items = new LinkedHashMap<>();
        checklists.items(List.of(run.checklistId())).getOrDefault(run.checklistId(), List.of())
                .forEach(i -> items.put(i.id(), i));
        Map<String, RoomCheck> checks = new LinkedHashMap<>();
        checks(room.roomId(), preArrival(run)).forEach(c -> checks.put(c.id(), c));
        Map<Long, Choice> chosen = new LinkedHashMap<>();
        Map<String, Choice> chosenChecks = new LinkedHashMap<>();
        for (Result r : input == null ? List.<Result>of() : input) {
            if (r != null && r.itemId() != null && checks.containsKey(r.itemId().trim())) {
                chosenChecks.put(r.itemId().trim(), choice(r));
                continue;
            }
            Long itemId = r == null ? null : InspectionScheduleService.parse(r.itemId()).orElse(null);
            String result = r == null || r.result() == null ? null : RESULTS.entrySet().stream()
                    .filter(e -> e.getValue().equalsIgnoreCase(r.result().trim()) || e.getKey().equalsIgnoreCase(r.result().trim()))
                    .map(Map.Entry::getKey).findFirst().orElse(null);
            if (itemId == null || !items.containsKey(itemId) || result == null) {
                throw FieldErrors.single("results", "Send Pass, Fail or Not checked for items of this checklist.");
            }
            String note = r.note() == null || r.note().isBlank() ? null : r.note().trim();
            if (note != null && note.length() > NOTE_MAX) {
                throw FieldErrors.single("results", "Keep each note under " + NOTE_MAX + " characters.");
            }
            chosen.put(itemId, new Choice(result, note, null, false));
        }
        Meters read = meters(room, meters);
        Map<Long, Stored> before = results(List.of(room.id())).getOrDefault(room.id(), List.of()).stream()
                .collect(Collectors.toMap(Stored::itemId, s -> s));
        boolean createRequests = run.scheduleId() == null || jdbc.sql(
                "SELECT create_requests FROM mnt_inspection_schedule WHERE id = :id").param("id", run.scheduleId())
                .query(Boolean.class).optional().orElse(true);
        Inventory.BedSlot info = roomInfo(run.buildingId()).get(room.roomId());
        Instant now = Instant.now(clock);
        List<String> created = new ArrayList<>();
        for (Map.Entry<Long, Choice> e : chosen.entrySet()) {
            ChecklistService.VersionItem item = items.get(e.getKey());
            String result = e.getValue().result();
            String note = e.getValue().note();
            Long requestId = before.containsKey(item.id()) ? before.get(item.id()).requestId() : null;
            if (result.equals("FAIL") && requestId == null && createRequests && info != null) {
                NewRequest request = createRequest(run, info, item, note, me.userId(), inspector(me), now);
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
        Map<String, StoredCheck> checksBefore = checkResults(List.of(room.id())).getOrDefault(room.id(), List.of())
                .stream().collect(Collectors.toMap(c -> checkId(c.key()), c -> c));
        Map<Long, Inventory.FurnitureLine> lines = new HashMap<>();
        inventory.furnitureLines(room.roomId()).forEach(l -> lines.put(l.id(), l));
        for (Map.Entry<String, Choice> e : chosenChecks.entrySet()) {
            RoomCheck check = checks.get(e.getKey());
            Choice choice = e.getValue();
            String result = choice.result();
            String note = choice.note();
            StoredCheck previous = checksBefore.get(check.id());
            Long requestId = previous != null ? previous.requestId() : null;
            boolean handled = previous != null && Objects.equals(previous.condition(), choice.condition());
            if (check.kind().equals("furniture") && "MISSING".equals(choice.condition()) && choice.restock() && !handled) {
                long itemId = Long.parseLong(check.id().substring("furniture-".length()));
                Inventory.FurnitureLine line = lines.get(itemId);
                Optional<String> spare = line == null ? Optional.empty()
                        : inventory.planRestock(room.roomId(), line.typeId(), "Missing in inspection "
                                + InspectionScheduleService.code(run.id()) + " (" + check.assetCode() + ")", me.userId());
                if (spare.isPresent()) {
                    note = (note == null ? "" : note + " · ") + "Spare " + spare.get() + " planned from the store";
                    handled = true;
                }
            }
            if (result.equals("FAIL") && requestId == null && !handled && createRequests && info != null
                    && check.kind().equals("furniture")) {
                NewRequest request = furnitureRequest(run, info, check, note, me.userId(), inspector(me), now);
                requestId = request.id();
                created.add(request.code());
            }
            jdbc.sql("""
                    INSERT INTO mnt_inspection_room_check (inspection_room_id, check_key, result, note, created_request_id,
                                                           condition)
                    VALUES (:room, :key, :result, :note, :request, :condition)
                    ON CONFLICT (inspection_room_id, check_key) DO UPDATE SET result = EXCLUDED.result,
                           note = EXCLUDED.note, created_request_id = EXCLUDED.created_request_id,
                           condition = EXCLUDED.condition
                    """).param("room", room.id()).param("key", checkKey(check.id())).param("result", result)
                    .param("note", note == null || note.length() <= NOTE_MAX ? note : note.substring(0, NOTE_MAX))
                    .param("request", requestId).param("condition", choice.condition()).update();
            // Published when the condition changes, so saving a Room again adds no duplicate history (BE-OPS-16).
            boolean sameCondition = previous != null && Objects.equals(previous.condition(), choice.condition());
            if (check.kind().equals("furniture") && choice.condition() != null && !sameCondition) {
                long itemId = Long.parseLong(check.id().substring("furniture-".length()));
                events.publishEvent(new vn.fpt.campusstay.event.FurnitureDamaged(itemId, choice.condition(),
                        "Inspection " + InspectionScheduleService.code(run.id())
                                + (note == null || note.isBlank() ? "" : ": " + note),
                        me.userId()));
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
        results(List.of(room.id())).getOrDefault(room.id(), List.of()).forEach(s -> after.put(s.itemId(), s.result()));
        Map<String, String> checksAfter = new HashMap<>();
        checkResults(List.of(room.id())).getOrDefault(room.id(), List.of())
                .forEach(c -> checksAfter.put(checkId(c.key()), c.result()));
        boolean requireRoomChecks = preArrival(run) || !chosenChecks.isEmpty() || !checksAfter.isEmpty();
        boolean done = items.keySet().stream().allMatch(i -> after.containsKey(i) && !after.get(i).equals("NOT_CHECKED"))
                && (!requireRoomChecks || checks.keySet().stream()
                        .allMatch(k -> checksAfter.containsKey(k) && !checksAfter.get(k).equals("NOT_CHECKED")))
                && (metersRead || !preArrival(run));
        if (done) {
            jdbc.sql("""
                    UPDATE mnt_inspection_room SET status = 'INSPECTED', inspected_at = :now,
                           inspected_by = coalesce(inspected_by, :by) WHERE id = :id
                    """).param("now", Timestamp.from(now)).param("by", me.userId()).param("id", room.id()).update();
        }
        started(run);
        return new Saved(created);
    }

    @Transactional
    public void unreachable(String id, String roomCode) {
        currentUser.require(Permission.PROCESS_MAINTENANCE);
        Run run = run(id, true);
        open(run);
        RoomRow room = room(run, roomCode);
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
        Run run = run(id, true);
        open(run);
        List<RoomRow> rows = roomRows(run.id());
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

    /** Days to inspect the Rooms a run left out. */
    private static final int FOLLOW_UP_DAYS = 3;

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
        Run run = run(id, true);
        open(run);
        RoomRow room = room(run, roomCode);
        if (room.status().equals("PENDING")) {
            throw ApiException.conflict("ROOM_OPEN", "This Room is still open.");
        }
        jdbc.sql("UPDATE mnt_inspection_room SET status = 'PENDING', inspected_at = NULL WHERE id = :id")
                .param("id", room.id()).update();
        audit.record("INSPECTION_ROOM_REOPENED", AuditLog.Tone.INFO, "Inspection run", run.id(),
                InspectionScheduleService.code(run.id()) + " · " + roomCode.trim(), null);
    }

    /** Days a sent run stays in the Staff list after its date. */
    private static final int SENT_RUNS_DAYS = 30;

    /**
     * Every run of the Blocks the user can open: the runs not sent yet that have started (the user's own first, then
     * the oldest) and the runs sent in the last {@value #SENT_RUNS_DAYS} days, to read and export them.
     */
    @Transactional(readOnly = true)
    public RunsPage runs(String block) {
        AuthenticatedUser me = currentUser.require(Permission.PROCESS_MAINTENANCE);
        Set<Long> buildings = blockScope.resolve(block).ids();
        LocalDate today = LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE));
        boolean staffOnly = me.role() == Role.STAFF;
        List<Run> runs = jdbc.sql("""
                SELECT r.* FROM mnt_inspection_run r
                LEFT JOIN mnt_inspection_schedule s ON s.id = r.schedule_id
                WHERE r.building_id IN (:b) AND r.run_date <= :today
                  AND (:staffOnly = FALSE OR r.inspector_id = :me OR r.inspector_id IS NULL)
                  AND (r.status <> 'SUBMITTED' OR r.run_date >= :since)
                ORDER BY (s.kind = 'PRE_ARRIVAL' OR s.scope = 'INCOMING') DESC, (r.status = 'SUBMITTED'),
                         (r.inspector_id = :me) DESC NULLS LAST, r.run_date, r.id
                """).param("b", List.copyOf(buildings)).param("today", today)
                .param("since", today.minusDays(SENT_RUNS_DAYS)).param("me", me.userId())
                .param("staffOnly", staffOnly)
                .query((rs, i) -> run(rs)).list();
        return new RunsPage(runs.stream().map(this::view).toList());
    }

    /** One run of the Blocks, open or sent. */
    @Transactional(readOnly = true)
    public Current runView(String id) {
        currentUser.require(Permission.PROCESS_MAINTENANCE);
        return new Current(view(run(id, false)));
    }

    /**
     * A photo of a Room of an open run: of a furniture check ({@code itemId} "furniture-<id>") or, without it, of
     * the meters; at most {@code handover.max_photos} each, JPEG or PNG.
     */
    @Transactional
    public Photo addPhoto(String id, String roomCode, String itemId, String fileName, byte[] bytes) {
        AuthenticatedUser me = currentUser.require(Permission.PROCESS_MAINTENANCE);
        Run run = run(id, true);
        open(run);
        RoomRow room = room(run, roomCode);
        String key = null;
        if (itemId != null && !itemId.isBlank()) {
            String value = itemId.trim();
            boolean known = checks(room.roomId(), true).stream()
                    .anyMatch(c -> c.kind().equals("furniture") && c.id().equals(value));
            if (!known) {
                throw FieldErrors.single("itemId", "Choose a furniture item of this Room.");
            }
            key = "FURNITURE:" + value.substring("furniture-".length());
        }
        if (bytes == null || bytes.length == 0) {
            throw FieldErrors.single("photo", "Choose a photo.");
        }
        int max = Math.max(1, parameters.intValue("handover.max_photos"));
        long count = jdbc.sql("""
                SELECT count(*) FROM mnt_inspection_photo
                WHERE inspection_room_id = :r AND check_key IS NOT DISTINCT FROM CAST(:k AS VARCHAR)
                """).param("r", room.id()).param("k", key).query(Long.class).single();
        if (count >= max) {
            throw FieldErrors.single("photo", "Add at most " + max + " photos.");
        }
        FileStore.StoredFile file = files.store("mnt", fileName, bytes, FileStore.IMAGES, me.userId());
        long photoId = jdbc.sql("""
                INSERT INTO mnt_inspection_photo (inspection_room_id, check_key, file_id, taken_by)
                VALUES (:r, :k, :f, :by) RETURNING id
                """).param("r", room.id()).param("k", key).param("f", file.id()).param("by", me.userId())
                .query(Long.class).single();
        return new Photo(String.valueOf(photoId), key == null ? null : checkId(key), links.link(file.id()));
    }

    /** Removes a photo of a Room of an open run. */
    @Transactional
    public void removePhoto(String id, String roomCode, String photoId) {
        currentUser.require(Permission.PROCESS_MAINTENANCE);
        Run run = run(id, true);
        open(run);
        RoomRow room = room(run, roomCode);
        long photo = InspectionScheduleService.parse(photoId)
                .orElseThrow(() -> ApiException.notFound("This photo does not exist."));
        int deleted = jdbc.sql("DELETE FROM mnt_inspection_photo WHERE id = :id AND inspection_room_id = :r")
                .param("id", photo).param("r", room.id()).update();
        if (deleted == 0) {
            throw ApiException.notFound("This photo does not exist.");
        }
    }

    private Map<Long, List<Photo>> photos(List<Long> roomIds) {
        if (roomIds.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("""
                SELECT id, inspection_room_id, check_key, file_id FROM mnt_inspection_photo
                WHERE inspection_room_id IN (:rooms) ORDER BY id
                """).param("rooms", roomIds)
                .query((rs, i) -> Map.entry(rs.getLong("inspection_room_id"),
                        new Photo(String.valueOf(rs.getLong("id")),
                                rs.getString("check_key") == null ? null : checkId(rs.getString("check_key")),
                                links.link(rs.getLong("file_id")))))
                .list().stream().collect(Collectors.groupingBy(Map.Entry::getKey, LinkedHashMap::new,
                        Collectors.mapping(Map.Entry::getValue, Collectors.toList())));
    }

    /** The next run of each active schedule in the Blocks, soonest first. */
    @Transactional(readOnly = true)
    public UpcomingPage upcoming(String block) {
        AuthenticatedUser me = currentUser.require(Permission.PROCESS_MAINTENANCE);
        Set<Long> buildings = blockScope.resolve(block).ids();
        boolean staffOnly = me.role() == Role.STAFF;
        record Row(long id, String name, String scope, Integer floor, Instant next) {
        }
        List<Row> rows = jdbc.sql("""
                SELECT id, name, scope, floors[1] AS floor, next_run_at FROM mnt_inspection_schedule
                WHERE building_id IN (:b) AND status = 'ACTIVE' AND next_run_at > :now
                  AND (:staffOnly = FALSE OR assignee_id = :me)
                ORDER BY next_run_at, id
                """).param("b", List.copyOf(buildings)).param("now", Timestamp.from(Instant.now(clock)))
                .param("me", me.userId()).param("staffOnly", staffOnly)
                .query((rs, i) -> new Row(rs.getLong("id"), rs.getString("name"), rs.getString("scope"),
                        rs.getObject("floor", Integer.class), rs.getTimestamp("next_run_at").toInstant()))
                .list();
        return new UpcomingPage(rows.stream().map(r -> new Upcoming(String.valueOf(r.id()),
                LocalDate.ofInstant(r.next(), TimeConfig.CAMPUS_ZONE), InspectionScheduleService.scopeLabel(r.scope(), r.floor()), r.name()))
                .toList());
    }

    // ---------------------------------------------------------------- helpers

    private RunView view(Run run) {
        List<RoomRow> rows = roomRows(run.id());
        List<Long> roomIds = rows.stream().map(RoomRow::id).toList();
        Map<Long, List<Stored>> results = results(roomIds);
        Map<Long, List<StoredCheck>> checkResults = checkResults(roomIds);
        int failed = (int) results.values().stream().flatMap(List::stream).filter(s -> s.result().equals("FAIL")).count()
                + (int) checkResults.values().stream().flatMap(List::stream).filter(c -> c.result().equals("FAIL")).count();
        record Head(String name, String scope, Integer floor) {
        }
        Head head = run.scheduleId() == null ? new Head(null, null, null) : jdbc.sql(
                "SELECT name, scope, floors[1] AS floor FROM mnt_inspection_schedule WHERE id = :id")
                .param("id", run.scheduleId())
                .query((rs, i) -> new Head(rs.getString("name"), rs.getString("scope"), rs.getObject("floor", Integer.class)))
                .optional().orElse(new Head(null, null, null));
        ChecklistService.Version version = checklists.versionById(run.checklistId()).orElseThrow();
        List<ChecklistService.Item> items = checklists.items(List.of(version.id())).getOrDefault(version.id(), List.of())
                .stream().map(checklists::item).toList();
        return new RunView(InspectionScheduleService.code(run.id()), run.date(), run.dueAt(), head.name(),
                head.scope() == null ? null : InspectionScheduleService.scopeLabel(head.scope(), head.floor()), rows.size(),
                (int) rows.stream().filter(r -> r.status().equals("INSPECTED")).count(), failed,
                (int) rows.stream().filter(r -> r.status().equals("UNREACHABLE")).count(),
                run.inspectorId() == null ? null : users.displayNames(List.of(run.inspectorId())).get(run.inspectorId()),
                new ChecklistView(version.name(), "v" + version.version(), items),
                run.status().equals("SUBMITTED") ? "Submitted" : "Open",
                blockCodes.codesByIds(Set.of(run.buildingId())).get(run.buildingId()),
                run.inspectorId() != null ? run.inspectorId() == currentUser.id()
                        : currentUser.require(Permission.PROCESS_MAINTENANCE).role() == Role.STAFF,
                !run.status().equals("SUBMITTED") && run.dueAt().isBefore(Instant.now(clock)),
                inventory.conditionLevels());
    }

    /**
     * The Room's own checks: the residents it has now (not in a pre-arrival run: the Room is empty until its new
     * residents arrive, so there is nobody to count), and its furniture items.
     */
    private List<RoomCheck> checks(long roomId, boolean preArrival) {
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

    private static String checkKey(String checkId) {
        return checkId.equals("people") ? "PEOPLE" : "FURNITURE:" + checkId.substring("furniture-".length());
    }

    private static String checkId(String key) {
        return key.equals("PEOPLE") ? "people" : "furniture-" + key.substring("FURNITURE:".length());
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
                : r.result() == null ? null : RESULTS.entrySet().stream()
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
        return new Choice(result, note, condition, Boolean.TRUE.equals(r.restock()));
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
        }
        return meters;
    }

    /** The run belongs to a pre-arrival schedule: its Rooms need their meters read. */
    private boolean preArrival(Run run) {
        return run.scheduleId() != null && jdbc.sql("SELECT kind FROM mnt_inspection_schedule WHERE id = :id")
                .param("id", run.scheduleId()).query(String.class).optional().map("PRE_ARRIVAL"::equals).orElse(false);
    }

    /** A furniture item failed: a Furniture Maintenance Request naming it, whose history the item keeps. */
    private Long currentTermId() {
        List<TermSummary> published = terms.publishedTerms();
        return published.stream().filter(TermSummary::current).findFirst()
                .or(() -> published.stream().reduce((a, b) -> b))
                .map(TermSummary::id).orElse(null);
    }

    private NewRequest furnitureRequest(Run run, Inventory.BedSlot room, RoomCheck check, String note, long reporter,
            Long assignee, Instant now) {
        String code = InspectionScheduleService.code(run.id());
        long itemId = Long.parseLong(check.id().substring("furniture-".length()));
        String title = check.type() + " " + check.assetCode() + " needs a repair";
        NewRequest row = jdbc.sql("""
                WITH next AS (SELECT nextval(pg_get_serial_sequence('mnt_request', 'id')) AS id)
                INSERT INTO mnt_request (id, code, term_id, room_id, building_id, room_code, reporter_id, source, title,
                                         description, category, location, urgency, priority, staff_may_enter,
                                         reported_at, furniture_item_id, assignee_id, status)
                OVERRIDING SYSTEM VALUE
                SELECT id, 'MR-' || lpad(id::text, greatest(6, length(id::text)), '0'), :term, :room, :building, :roomCode,
                       :reporter, 'INSPECTION', :title, :description, 'FURNITURE', 'ROOM', 'NORMAL', 'MEDIUM', TRUE, :now,
                       :item, :assignee, CASE WHEN :assignee::bigint IS NULL THEN 'SUBMITTED' ELSE 'ASSIGNED' END
                FROM next
                RETURNING id, code
                """)
                .param("term", currentTermId())
                .param("room", room.roomId()).param("building", room.buildingId()).param("roomCode", room.roomCode())
                .param("reporter", reporter).param("title", title.length() > 150 ? title.substring(0, 150) : title)
                .param("description", note != null ? note : "Failed in inspection " + code + ".")
                .param("now", Timestamp.from(now)).param("item", itemId).param("assignee", assignee)
                .query((rs, i) -> new NewRequest(rs.getLong("id"), rs.getString("code"))).single();
        requests.event(row.id(), reporter, "STAFF", "Created from inspection " + code, null, false, now);
        assignedToInspector(row.id(), assignee, now);
        tellResidents(row, room, title, assignee, code);
        events.publishEvent(new MaintenanceReported(row.id(), row.code(), room.buildingId(), "FURNITURE", "NORMAL"));
        events.publishEvent(new FurnitureRepairLogged(itemId, row.code(), title, "Reported", reporter));
        return row;
    }

    private NewRequest createRequest(Run run, Inventory.BedSlot room, ChecklistService.VersionItem item, String note,
            long reporter, Long assignee, Instant now) {
        String code = InspectionScheduleService.code(run.id());
        NewRequest row = jdbc.sql("""
                WITH next AS (SELECT nextval(pg_get_serial_sequence('mnt_request', 'id')) AS id)
                INSERT INTO mnt_request (id, code, term_id, room_id, building_id, room_code, reporter_id, source, title,
                                         description, category, location, urgency, priority, staff_may_enter,
                                         reported_at, assignee_id, status)
                OVERRIDING SYSTEM VALUE
                SELECT id, 'MR-' || lpad(id::text, greatest(6, length(id::text)), '0'), :term, :room, :building, :roomCode,
                       :reporter, 'INSPECTION', :title, :description, :category, 'ROOM', :urgency, :priority, TRUE, :now,
                       :assignee, CASE WHEN :assignee::bigint IS NULL THEN 'SUBMITTED' ELSE 'ASSIGNED' END
                FROM next
                RETURNING id, code
                """)
                .param("term", currentTermId())
                .param("room", room.roomId()).param("building", room.buildingId()).param("roomCode", room.roomCode())
                .param("reporter", reporter).param("title", item.label().length() > 150 ? item.label().substring(0, 150)
                        : item.label())
                .param("description", note != null ? note : "Failed in inspection " + code + ".")
                .param("category", item.category()).param("urgency", item.severity().equals("CRITICAL") ? "URGENT" : "NORMAL")
                .param("priority", PRIORITY.get(item.severity())).param("now", Timestamp.from(now))
                .param("assignee", assignee)
                .query((rs, i) -> new NewRequest(rs.getLong("id"), rs.getString("code"))).single();
        requests.event(row.id(), reporter, "STAFF", "Created from inspection " + code, null, false, now);
        assignedToInspector(row.id(), assignee, now);
        tellResidents(row, room, item.label(), assignee, code);
        events.publishEvent(new MaintenanceReported(row.id(), row.code(), room.buildingId(), item.category(),
                item.severity().equals("CRITICAL") ? "URGENT" : "NORMAL"));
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
     * Block's routing rule is not asked). A Manager's inspection leaves it to the routing rule.
     */
    private static Long inspector(AuthenticatedUser me) {
        return me.role() == Role.STAFF ? me.userId() : null;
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

    /**
     * A run nobody holds (its inspector left or was disabled) is open to the Block's Staff (the scope was checked):
     * reading it is allowed, and the first one to change it takes it.
     */
    private void requireAssigned(Run run, boolean lock) {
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

    private static void open(Run run) {
        if (run.status().equals("SUBMITTED")) {
            throw ApiException.conflict("RUN_SUBMITTED", "This inspection run is already submitted.");
        }
    }

    private Run run(String id, boolean lock) {
        String value = id == null ? "" : id.trim().toUpperCase(Locale.ROOT).replaceFirst("^INS-", "");
        Run run = InspectionScheduleService.parse(value).flatMap(n -> jdbc.sql("SELECT * FROM mnt_inspection_run WHERE id = :id"
                + (lock ? " FOR UPDATE" : "")).param("id", n).query((rs, i) -> run(rs)).optional())
                .orElseThrow(() -> ApiException.notFound("This inspection run does not exist."));
        blockScope.check(run.buildingId());
        if (lock || currentUser.require(Permission.PROCESS_MAINTENANCE).role() == Role.STAFF) {
            requireAssigned(run, lock);
        }
        return run;
    }

    private RoomRow room(Run run, String roomCode) {
        String code = roomCode == null ? "" : roomCode.trim();
        Map<Long, Inventory.BedSlot> info = roomInfo(run.buildingId());
        return roomRows(run.id()).stream()
                .filter(r -> info.containsKey(r.roomId()) && info.get(r.roomId()).roomCode().equalsIgnoreCase(code))
                .findFirst().orElseThrow(() -> ApiException.notFound("Room " + code + " is not in this run."));
    }

    private List<RoomRow> roomRows(long runId) {
        return jdbc.sql("""
                SELECT id, room_id, status, electricity, water, meter_replaced FROM mnt_inspection_room
                WHERE run_id = :run ORDER BY id
                """).param("run", runId)
                .query((rs, i) -> new RoomRow(rs.getLong("id"), rs.getLong("room_id"), rs.getString("status"),
                        rs.getBigDecimal("electricity") == null ? null : new Meters(rs.getBigDecimal("electricity"),
                                rs.getBigDecimal("water"), rs.getBoolean("meter_replaced"))))
                .list();
    }

    private Map<Long, List<Stored>> results(List<Long> roomIds) {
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

    private record StoredCheck(String key, String result, String note, Long requestId, String condition) {
    }

    private Map<Long, List<StoredCheck>> checkResults(List<Long> roomIds) {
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
    private Map<Long, Inventory.BedSlot> roomInfo(long buildingId) {
        Map<Long, Inventory.BedSlot> rooms = new HashMap<>();
        inventory.bedsOfBuilding(buildingId).forEach(b -> rooms.putIfAbsent(b.roomId(), b));
        return rooms;
    }

    private static String status(RoomRow r, boolean anyAnswered) {
        return switch (r.status()) {
            case "INSPECTED" -> "Done";
            case "UNREACHABLE" -> "Not reachable";
            default -> anyAnswered ? "In progress" : "To do";
        };
    }

    private static Run run(ResultSet rs) throws SQLException {
        return new Run(rs.getLong("id"), rs.getObject("schedule_id", Long.class), rs.getLong("building_id"),
                rs.getLong("checklist_id"), rs.getObject("run_date", LocalDate.class),
                rs.getTimestamp("due_at").toInstant(), rs.getObject("inspector_id", Long.class), rs.getString("status"));
    }
}
