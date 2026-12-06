package vn.fpt.campusstay.service.maintenance;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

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
import vn.fpt.campusstay.service.setting.Catalog;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.repository.maintenance.RequestStore;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.dto.PageQuery;
import vn.fpt.campusstay.service.maintenance.InspectionRunService.ChecklistView;
import vn.fpt.campusstay.service.maintenance.InspectionRunService.Current;
import vn.fpt.campusstay.service.maintenance.InspectionRunService.Photo;
import vn.fpt.campusstay.service.maintenance.InspectionRunService.PreviousMeters;
import vn.fpt.campusstay.service.maintenance.InspectionRunService.Result;
import vn.fpt.campusstay.service.maintenance.InspectionRunService.RoomItem;
import vn.fpt.campusstay.service.maintenance.InspectionRunService.RoomsPage;
import vn.fpt.campusstay.service.maintenance.InspectionRunService.RunView;
import vn.fpt.campusstay.service.maintenance.InspectionRunService.RunsPage;
import vn.fpt.campusstay.service.maintenance.InspectionRunService.Upcoming;
import vn.fpt.campusstay.service.maintenance.InspectionRunService.UpcomingPage;
import vn.fpt.campusstay.service.maintenance.InspectionRunStore.RoomRow;
import vn.fpt.campusstay.service.maintenance.InspectionRunStore.Run;
import vn.fpt.campusstay.service.maintenance.InspectionRunStore.Stored;
import vn.fpt.campusstay.service.maintenance.InspectionRunStore.StoredCheck;

/** Inspection runs as the screens show them: the current run, its Rooms, sent runs and the ones to come. */
@Service
public class InspectionRuns {

    /** Days a sent run stays in the Staff list after its date. */
    private static final int SENT_RUNS_DAYS = 30;

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final BlockScope blockScope;
    private final UserDirectory users;
    private final Inventory inventory;
    private final Catalog catalog;
    private final ChecklistService checklists;
    private final Billing billing;
    private final Clock clock;
    private final BlockDirectory blockCodes;
    private final FileLinks links;
    private final InspectionRunStore store;

    public InspectionRuns(JdbcClient jdbc, CurrentUser currentUser, BlockScope blockScope, UserDirectory users,
            Inventory inventory, Catalog catalog, ChecklistService checklists, Billing billing, Clock clock,
            BlockDirectory blockCodes, FileLinks links, InspectionRunStore store) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.blockScope = blockScope;
        this.users = users;
        this.inventory = inventory;
        this.catalog = catalog;
        this.checklists = checklists;
        this.billing = billing;
        this.clock = clock;
        this.blockCodes = blockCodes;
        this.links = links;
        this.store = store;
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
                .query((rs, i) -> InspectionRunStore.runRow(rs)).optional();
        return new Current(run.map(this::view).orElse(null));
    }

    @Transactional(readOnly = true)
    public RoomsPage rooms(String id, PageQuery page) {
        currentUser.require(Permission.PROCESS_MAINTENANCE);
        Run run = store.run(id, false);
        Map<Long, Inventory.BedSlot> roomInfo = store.roomInfo(run.buildingId());
        List<RoomRow> rows = store.roomRows(run.id()).stream()
                .sorted(Comparator.comparing((RoomRow r) -> "INSPECTED".equals(r.status()) || "UNREACHABLE".equals(r.status()))
                        .thenComparing(r -> roomInfo.containsKey(r.roomId()) ? roomInfo.get(r.roomId()).roomCode() : ""))
                .toList();
        Map<Long, List<Stored>> results = store.results(rows.stream().map(RoomRow::id).toList());
        Map<Long, List<StoredCheck>> checkResults = store.checkResults(rows.stream().map(RoomRow::id).toList());
        Map<Long, String> types = catalog.roomTypes().stream()
                .collect(Collectors.toMap(Catalog.RoomTypeInfo::id, Catalog.RoomTypeInfo::name));
        Map<Long, String> classes = catalog.roomClasses().stream()
                .collect(Collectors.toMap(Catalog.RoomClassInfo::id, Catalog.RoomClassInfo::name));
        boolean preArrival = store.preArrival(run);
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
        record ReqMeta(String code, String status, Instant repairedAt, int residents) {
        }
        Map<Long, ReqMeta> reqMeta = new HashMap<>();
        if (!requestIds.isEmpty()) {
            jdbc.sql("""
                    SELECT r.id, r.code, r.status, coalesce(r.closed_at, r.resolved_at) AS repaired_at,
                           (SELECT count(*) FROM asg_allocation a
                            JOIN inv_bed b ON b.id = a.bed_id
                            WHERE b.room_id = r.room_id AND a.status = 'ACTIVE' AND a.resident_at IS NOT NULL) AS residents
                    FROM mnt_request r WHERE r.id IN (:ids)
                    """)
                    .param("ids", List.copyOf(requestIds))
                    .query((rs, i) -> Map.entry(rs.getLong("id"),
                            new ReqMeta(rs.getString("code"), rs.getString("status"),
                                    rs.getTimestamp("repaired_at") == null ? null : rs.getTimestamp("repaired_at").toInstant(),
                                    rs.getInt("residents"))))
                    .list().forEach(e -> reqMeta.put(e.getKey(), e.getValue()));
        }
        List<RoomItem> items = rows.stream().skip(page.offset()).limit(page.limit()).map(r -> {
            Inventory.BedSlot info = roomInfo.get(r.roomId());
            List<Stored> stored = results.getOrDefault(r.id(), List.of());
            List<StoredCheck> answered = checkResults.getOrDefault(r.id(), List.of());
            List<Result> all = new ArrayList<>();
            for (Stored s : stored) {
                ReqMeta m = s.requestId() == null ? null : reqMeta.get(s.requestId());
                boolean fixed = m != null && ("CLOSED".equals(m.status())
                        || ("RESOLVED".equals(m.status()) && m.residents() == 0));
                String resLabel = fixed ? "Pass" : InspectionRunStore.RESULTS.get(s.result());
                String noteText = s.note();
                if (fixed) {
                    String rep = "Repaired: " + m.code();
                    if (noteText == null || noteText.isBlank()) {
                        noteText = rep;
                    } else if (!noteText.contains(rep)) {
                        noteText = noteText + " · " + rep;
                    }
                }
                all.add(new Result(String.valueOf(s.itemId()), resLabel, noteText, null, null,
                        m == null ? null : m.code(), m == null ? null : RequestStore.statusLabel(m.status()),
                        fixed ? m.repairedAt() : null, null));
            }
            for (StoredCheck c : answered) {
                ReqMeta m = c.requestId() == null ? null : reqMeta.get(c.requestId());
                boolean fixed = m != null && ("CLOSED".equals(m.status())
                        || ("RESOLVED".equals(m.status()) && m.residents() == 0));
                boolean isFurn = c.key() != null && c.key().startsWith("FURNITURE:");
                String resLabel = fixed ? "Pass" : InspectionRunStore.RESULTS.get(c.result());
                String condLabel = fixed && isFurn ? "Good"
                        : (c.condition() == null ? null : InspectionRunService.CONDITIONS.get(c.condition()));
                String noteText = c.note();
                if (fixed) {
                    String rep = "Repaired: " + m.code();
                    if (noteText == null || noteText.isBlank()) {
                        noteText = rep;
                    } else if (!noteText.contains(rep)) {
                        noteText = noteText + " · " + rep;
                    }
                }
                all.add(new Result(InspectionRunStore.checkId(c.key()), resLabel, noteText, condLabel, null,
                        m == null ? null : m.code(), m == null ? null : RequestStore.statusLabel(m.status()),
                        fixed ? m.repairedAt() : null, null));
            }
            PreviousMeters previousMeters = billing.lastReading(r.roomId())
                    .map(m -> new PreviousMeters(m.electricity(), m.water(), m.date())).orElse(null);
            List<String> roomRequests = new java.util.LinkedHashSet<String>() {{
                stored.stream().map(Stored::requestId).filter(Objects::nonNull).map(reqMeta::get)
                        .filter(Objects::nonNull).map(ReqMeta::code).forEach(this::add);
                answered.stream().map(StoredCheck::requestId).filter(Objects::nonNull).map(reqMeta::get)
                        .filter(Objects::nonNull).map(ReqMeta::code).forEach(this::add);
            }}.stream().toList();
            return new RoomItem(info == null ? null : info.roomCode(), info == null ? null : types.get(info.roomTypeId()),
                    info == null ? null : classes.get(info.roomClassId()),
                    status(r, stored.stream().anyMatch(s -> !s.result().equals("NOT_CHECKED"))
                            || answered.stream().anyMatch(c -> !c.result().equals("NOT_CHECKED"))),
                    all, store.roomChecks(r.roomId(), preArrival, answered), r.meters(), preArrival, previousMeters,
                    photos.getOrDefault(r.id(), List.of()), inspectedAt.get(r.id()), roomRequests);
        }).toList();
        return new RoomsPage(items, rows.size());
    }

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
                ORDER BY (r.status = 'SUBMITTED'), (s.kind = 'PRE_ARRIVAL' OR s.scope = 'INCOMING') DESC,
                         (r.inspector_id = :me) DESC NULLS LAST, r.run_date DESC, r.id DESC
                """).param("b", List.copyOf(buildings)).param("today", today)
                .param("since", today.minusDays(SENT_RUNS_DAYS)).param("me", me.userId())
                .param("staffOnly", staffOnly)
                .query((rs, i) -> InspectionRunStore.runRow(rs)).list();
        return new RunsPage(runs.stream().map(this::view).toList());
    }

    /** One run of the Blocks, open or sent. */
    @Transactional(readOnly = true)
    public Current runView(String id) {
        currentUser.require(Permission.PROCESS_MAINTENANCE);
        return new Current(view(store.run(id, false)));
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
                                rs.getString("check_key") == null ? null : InspectionRunStore.checkId(rs.getString("check_key")),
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
        List<RoomRow> rows = store.roomRows(run.id());
        List<Long> roomIds = rows.stream().map(RoomRow::id).toList();
        Map<Long, List<Stored>> results = store.results(roomIds);
        Map<Long, List<StoredCheck>> checkResults = store.checkResults(roomIds);
        int failed = (int) results.values().stream().flatMap(List::stream).filter(s -> s.result().equals("FAIL")).count()
                + (int) checkResults.values().stream().flatMap(List::stream)
                        .filter(c -> c.result().equals("FAIL") || "WORN".equals(c.condition())
                                || "DAMAGED".equals(c.condition()) || "MISSING".equals(c.condition())).count();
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
                run.status().equals("SUBMITTED") ? "Submitted" : store.paused(run) ? "Paused" : "Open",
                blockCodes.codesByIds(Set.of(run.buildingId())).get(run.buildingId()),
                run.inspectorId() != null ? run.inspectorId() == currentUser.id()
                        : currentUser.require(Permission.PROCESS_MAINTENANCE).role() == Role.STAFF,
                !run.status().equals("SUBMITTED") && run.dueAt().isBefore(Instant.now(clock)),
                inventory.conditionLevels());
    }

    private static String status(RoomRow r, boolean anyAnswered) {
        return switch (r.status()) {
            case "INSPECTED" -> "Done";
            case "UNREACHABLE" -> "Not reachable";
            default -> anyAnswered ? "In progress" : "To do";
        };
    }
}
