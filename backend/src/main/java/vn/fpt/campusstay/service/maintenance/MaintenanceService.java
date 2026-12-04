package vn.fpt.campusstay.service.maintenance;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.service.assignment.Residences;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.BlockScope;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Role;
import vn.fpt.campusstay.service.auth.UserDirectory;
import vn.fpt.campusstay.service.inventory.Inventory;
import vn.fpt.campusstay.service.setting.Lookups;
import vn.fpt.campusstay.service.setting.Parameters;
import vn.fpt.campusstay.event.FurnitureRepairLogged;
import vn.fpt.campusstay.event.MaintenanceReported;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.common.file.FileStore;
import vn.fpt.campusstay.repository.maintenance.RequestStore;

/**
 * The student side of Maintenance Requests: report a problem in the Room the
 * student is checked in to (with photos), follow it, and confirm the fix or
 * reopen it. Also the option lists both portals use.
 */
@Service
public class MaintenanceService {

    public record StaffOption(String id, String name, List<String> skills) {
    }

    /**
     * A furniture item of the Room the request may name; {@code label} e.g. {@code Air conditioner · AC-A501-1}.
     *
     * @param categories the MAINTENANCE_CATEGORY labels a student's request about the item may have (V187)
     * @param location   the MAINTENANCE_LOCATION label of where the item stands
     */
    public record FurnitureOption(String id, String assetCode, String type, String typeVi, List<String> categories,
            String location) {
    }

    /** Locations grouped by where they are: in the student's Room or outside it (corridor, common area). */
    public record LocationGroup(String name, boolean inRoom, List<String> locations) {
    }

    /**
     * {@code furniture}: the items of the student's Room (empty for staff and for students not living in a Room);
     * {@code locationGroups}: {@code locations} in two groups, the Room first.
     */
    public record Options(List<String> categories, List<String> locations, List<String> priorities,
            List<StaffOption> staff, List<FurnitureOption> furniture, List<LocationGroup> locationGroups) {
    }

    public record Photo(String name, byte[] bytes) {
    }

    public record ReportCommand(String title, String description, String category, String location, String urgency,
            String staffMayEnter, List<Photo> photos, String furnitureItemId) {
    }

    public record Created(String id) {
    }

    public record StudentEvent(String who, Instant at, String message) {
    }

    public record StudentView(String id, String title, String status, String room, String category, String location,
            Instant reportedAt, String assignee, String visitWindow, String description, List<StudentEvent> events,
            boolean reportedByYou) {
    }

    static final String MAINTENANCE = "MAINTENANCE";

    private final JdbcClient jdbc;
    private final RequestStore requests;
    private final CurrentUser currentUser;
    private final BlockScope blockScope;
    private final Residences residences;
    private final UserDirectory users;
    private final Lookups lookups;
    private final Parameters parameters;
    private final FileStore files;
    private final Inventory inventory;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final RequestAudience audience;
    private final ReportOneRepairs reportOne;
    private final MaintenanceLevels levels;

    public MaintenanceService(JdbcClient jdbc, RequestStore requests, CurrentUser currentUser, BlockScope blockScope,
            Residences residences, UserDirectory users, Lookups lookups, Parameters parameters, FileStore files,
            Inventory inventory, ApplicationEventPublisher events, Clock clock, RequestAudience audience,
            ReportOneRepairs reportOne, MaintenanceLevels levels) {
        this.levels = levels;
        this.reportOne = reportOne;
        this.audience = audience;
        this.jdbc = jdbc;
        this.requests = requests;
        this.currentUser = currentUser;
        this.blockScope = blockScope;
        this.residences = residences;
        this.users = users;
        this.lookups = lookups;
        this.parameters = parameters;
        this.files = files;
        this.inventory = inventory;
        this.events = events;
        this.clock = clock;
    }

    /** Locations in the student's own Room; the other active ones (corridor, common area) are outside it. */
    private static final Set<String> IN_ROOM_LOCATIONS = Set.of("ROOM", "BATHROOM", "BALCONY");

    /** @param forWhom {@code student} or {@code staff}; the staff list needs a back-office user */
    @Transactional(readOnly = true)
    public Options options(String forWhom) {
        AuthenticatedUser user = currentUser.get();
        List<String> categories = labels("MAINTENANCE_CATEGORY");
        List<String> locations = labels("MAINTENANCE_LOCATION");
        List<Lookups.Lookup> places = lookups.list("MAINTENANCE_LOCATION");
        List<LocationGroup> groups = List.of(
                new LocationGroup("In your Room", true, places.stream()
                        .filter(l -> IN_ROOM_LOCATIONS.contains(l.code())).map(Lookups.Lookup::label).toList()),
                new LocationGroup("Outside your Room", false, places.stream()
                        .filter(l -> !IN_ROOM_LOCATIONS.contains(l.code())).map(Lookups.Lookup::label).toList()));
        if (!"staff".equalsIgnoreCase(forWhom == null ? "" : forWhom.trim()) || !user.role().isBackOffice()) {
            List<FurnitureOption> furniture = user.role() != Role.STUDENT ? List.of()
                    : residences.current(user.userId()).filter(Residences.Residence::resident)
                            .map(home -> furnitureOf(home.roomId())).orElse(List.of());
            return new Options(categories, locations, List.of(), List.of(), furniture, groups);
        }
        return new Options(categories, locations, levels.activePriorityLabels(), staffOptions(blockScope.resolve(null).ids()),
                List.of(), groups);
    }

    /** The staff of these Blocks, maintenance handlers first, each with the kinds of work they handle. */
    List<StaffOption> staffOptions(Collection<Long> buildingIds) {
        List<Lookups.Lookup> handles = lookups.list("STAFF_HANDLE");
        Map<String, String> handleLabels = handles.stream()
                .collect(Collectors.toMap(Lookups.Lookup::code, Lookups.Lookup::label));
        List<String> order = handles.stream().map(Lookups.Lookup::code).toList();
        return users.staffOf(buildingIds).stream()
                .sorted(Comparator.comparing((UserDirectory.StaffMember m) -> !m.handles().contains(MAINTENANCE))
                        .thenComparing(UserDirectory.StaffMember::name))
                .map(m -> new StaffOption(String.valueOf(m.userId()), m.name(), m.handles().stream()
                        .filter(handleLabels::containsKey)
                        .sorted(Comparator.comparing((String h) -> !h.equals(MAINTENANCE)).thenComparing(order::indexOf))
                        .map(handleLabels::get).toList()))
                .toList();
    }

    /** One row of {@code mnt_category_furniture}: a category a furniture type belongs to, and where it stands. */
    private record TypeCategory(long typeId, String category, String location) {
    }

    private List<TypeCategory> typeCategories() {
        return jdbc.sql("SELECT furniture_type_id, category, location FROM mnt_category_furniture")
                .query((rs, i) -> new TypeCategory(rs.getLong(1), rs.getString(2), rs.getString(3))).list();
    }

    /**
     * The category codes a type belongs to. A type with no row at all (added by Admin after V187) belongs to
     * {@code OTHER} only, so it can still be reported.
     */
    private static List<String> categoriesOf(long typeId, List<TypeCategory> rows) {
        List<String> codes = rows.stream().filter(r -> r.typeId() == typeId).map(TypeCategory::category).toList();
        return codes.isEmpty() ? List.of("OTHER") : codes;
    }

    private static String locationOf(long typeId, List<TypeCategory> rows) {
        return rows.stream().filter(r -> r.typeId() == typeId).map(TypeCategory::location).findFirst().orElse("ROOM");
    }

    /** The Room's furniture items, as the request forms list them, each with its categories and location. */
    List<FurnitureOption> furnitureOf(long roomId) {
        List<TypeCategory> rows = typeCategories();
        Map<String, String> categoryLabels = lookups.list("MAINTENANCE_CATEGORY").stream()
                .collect(Collectors.toMap(Lookups.Lookup::code, Lookups.Lookup::label));
        Map<Long, Long> typeOf = inventory.furnitureLines(roomId).stream()
                .collect(Collectors.toMap(Inventory.FurnitureLine::id, Inventory.FurnitureLine::typeId));
        return inventory.furnitureOf(roomId).stream().map(f -> {
            long type = typeOf.getOrDefault(f.id(), -1L);
            return new FurnitureOption(String.valueOf(f.id()), f.assetCode(), f.type(), f.typeVi(),
                    categoriesOf(type, rows).stream().filter(categoryLabels::containsKey).map(categoryLabels::get).toList(),
                    label("MAINTENANCE_LOCATION", locationOf(type, rows)));
        }).toList();
    }

    /** The item, when it is one of the Room's; null for a blank id. */
    Long furnitureItem(Object value, long roomId, FieldErrors errors) {
        String id = value == null ? "" : String.valueOf(value).trim();
        if (id.isEmpty()) {
            return null;
        }
        Long item = id.length() < 19 && id.chars().allMatch(Character::isDigit) ? Long.parseLong(id) : null;
        boolean inRoom = item != null && inventory.furnitureOf(roomId).stream().anyMatch(f -> f.id() == item);
        errors.check(inRoom, "furnitureItemId", "Choose an item of this Room.");
        return inRoom ? item : null;
    }

    @Transactional
    public Created report(ReportCommand cmd) {
        long me = currentUser.require(Role.STUDENT).userId();
        Residences.Residence home = residences.current(me).filter(Residences.Residence::resident)
                .orElseThrow(() -> ApiException.conflict("NOT_CHECKED_IN",
                        "You can report a problem once you have checked in to your Room."));
        FieldErrors errors = new FieldErrors();
        String title = cmd.title() == null ? "" : cmd.title().trim();
        String description = cmd.description() == null ? "" : cmd.description().trim();
        errors.check(!title.isEmpty(), "title", "Give the problem a short title.");
        errors.check(title.length() <= 150, "title", "Keep the title under 150 characters.");
        errors.check(!description.isEmpty(), "description", "Describe the problem.");
        errors.check(description.length() <= 2000, "description", "Keep the description under 2,000 characters.");
        String category = lookups.find("MAINTENANCE_CATEGORY", cmd.category() == null ? "" : cmd.category().trim())
                .map(Lookups.Lookup::code).orElse(null);
        errors.check(category != null, "category", "Choose a category.");
        String urgency = RequestStore.urgencyCode(cmd.urgency() == null ? "Normal" : cmd.urgency()).orElse(null);
        errors.check(urgency != null, "urgency", "Choose Normal or Urgent.");
        List<Photo> photos = cmd.photos() == null ? List.of()
                : cmd.photos().stream().filter(p -> p.bytes() != null && p.bytes().length > 0).toList();
        int maxPhotos = parameters.intValue("upload.max_photos");
        long maxBytes = parameters.intValue("upload.max_photo_mb") * 1024L * 1024L;
        errors.check(photos.size() <= maxPhotos, "photos", "Attach at most " + maxPhotos + " photos.");
        errors.check(photos.stream().allMatch(p -> p.bytes().length <= maxBytes), "photos",
                "Each photo must be " + parameters.intValue("upload.max_photo_mb") + " MB or smaller.");
        Long furnitureItem = furnitureItem(cmd.furnitureItemId(), home.roomId(), errors);
        String location = lookups.find("MAINTENANCE_LOCATION", cmd.location() == null ? "" : cmd.location().trim())
                .map(Lookups.Lookup::code).orElse(null);
        if (furnitureItem != null) {
            // The item must be one the category is about (V187), and the request is where the item stands.
            List<TypeCategory> rows = typeCategories();
            long type = inventory.furnitureLines(home.roomId()).stream().filter(l -> l.id() == furnitureItem)
                    .mapToLong(Inventory.FurnitureLine::typeId).findFirst().orElse(-1L);
            errors.check(category == null || categoriesOf(type, rows).contains(category), "furnitureItemId",
                    "Choose an item of this category.");
            location = locationOf(type, rows);
        }
        errors.check(location != null, "location", "Choose where the problem is.");
        errors.throwIfAny();

        Instant now = Instant.now(clock);
        boolean staffMayEnter = Boolean.parseBoolean(cmd.staffMayEnter() == null ? "false" : cmd.staffMayEnter().trim());
        record Inserted(long id, String code) {
        }
        Inserted row = jdbc.sql("""
                WITH next AS (SELECT nextval(pg_get_serial_sequence('mnt_request', 'id')) AS id)
                INSERT INTO mnt_request (id, code, term_id, room_id, bed_id, building_id, room_code, reporter_id, source,
                                         title, description, category, location, urgency, priority, staff_may_enter,
                                         reported_at, furniture_item_id)
                OVERRIDING SYSTEM VALUE
                SELECT id, 'MR-' || lpad(id::text, greatest(6, length(id::text)), '0'), :term, :room, :bed, :building,
                       :roomCode, :reporter, 'STUDENT', :title, :description, :category, :location, :urgency, :priority,
                       :mayEnter, :now, :item
                FROM next
                RETURNING id, code
                """)
                .param("term", home.termId()).param("room", home.roomId()).param("bed", home.bedId())
                .param("building", home.buildingId()).param("roomCode", home.room()).param("reporter", me)
                .param("title", title).param("description", description).param("category", category)
                .param("location", location).param("urgency", urgency)
                .param("priority", levels.priorityForStudent(category, urgency)).param("mayEnter", staffMayEnter)
                .param("now", Timestamp.from(now)).param("item", furnitureItem)
                .query((rs, i) -> new Inserted(rs.getLong("id"), rs.getString("code"))).single();
        for (Photo photo : photos) {
            long fileId = files.store("mnt", photo.name(), photo.bytes(), FileStore.IMAGES, me).id();
            jdbc.sql("INSERT INTO mnt_request_photo (request_id, file_id) VALUES (:request, :file)")
                    .param("request", row.id()).param("file", fileId).update();
        }
        requests.event(row.id(), me, "STUDENT", "Request submitted", null, false, now);
        events.publishEvent(new MaintenanceReported(row.id(), row.code(), home.buildingId(), category, urgency));
        if (furnitureItem != null) {
            events.publishEvent(new FurnitureRepairLogged(furnitureItem, row.code(), title, "Reported", me));
        }
        return new Created(row.code());
    }

    @Transactional(readOnly = true)
    public StudentView studentView(String idOrCode) {
        long me = currentUser.require(Role.STUDENT).userId();
        RequestStore.Request r = visible(idOrCode, false);
        List<RequestStore.Event> history = requests.events(r.id()).stream().filter(e -> !e.internal()).toList();
        List<Long> people = new ArrayList<>(history.stream().map(RequestStore.Event::actorId)
                .filter(Objects::nonNull).toList());
        if (r.assigneeId() != null) {
            people.add(r.assigneeId());
        }
        Map<Long, String> names = users.displayNames(Set.copyOf(people));
        return new StudentView(r.code(), r.title(), RequestStore.statusLabel(r.status()), r.roomCode(),
                label("MAINTENANCE_CATEGORY", r.category()), label("MAINTENANCE_LOCATION", r.location()), r.reportedAt(),
                r.assigneeId() == null ? null : names.get(r.assigneeId()),
                RequestStore.visitWindow(r.visitStart(), r.visitEnd()), r.description(),
                history.stream().map(e -> new StudentEvent(e.actorId() == null ? "CampusStay" : names.get(e.actorId()),
                        e.at(), e.message() != null ? e.message() : e.text())).toList(),
                r.reporterId() == me);
    }

    /**
     * Resolved requests the student never confirmed close after {@code maintenance.auto_close_days} days, with a
     * "Closed automatically" event (BE-OPS-15). @return how many closed
     */
    @Transactional
    public int closeResolved() {
        Instant now = Instant.now(clock);
        int days = Math.max(1, parameters.intValue("maintenance.auto_close_days"));
        List<Long> closed = jdbc.sql("""
                UPDATE mnt_request SET status = 'CLOSED', closed_at = :now, version = version + 1
                WHERE status = 'RESOLVED' AND resolved_at < :before
                RETURNING id
                """).param("now", Timestamp.from(now))
                .param("before", Timestamp.from(now.minus(java.time.Duration.ofDays(days))))
                .query(Long.class).list();
        closed.forEach(id -> {
            requests.event(id, null, "SYSTEM", "Closed automatically",
                    "Closed automatically " + days + (days == 1 ? " day" : " days") + " after it was resolved.", false, now);
            requests.find(String.valueOf(id), false).ifPresent(reportOne::repaired);
        });
        return closed.size();
    }

    /** The student confirms the fix (closed) or says it is not fixed (back to the assignee). */
    @Transactional
    public void confirm(String idOrCode, Boolean fixed, String comment) {
        if (fixed == null) {
            throw FieldErrors.single("fixed", "Say whether the problem is fixed.");
        }
        long me = currentUser.require(Role.STUDENT).userId();
        RequestStore.Request r = visible(idOrCode, true);
        if (!r.status().equals("RESOLVED")) {
            throw ApiException.conflict("NOT_RESOLVED", "You can confirm the fix once the request is resolved.");
        }
        Instant now = Instant.now(clock);
        String note = comment == null || comment.isBlank() ? null : comment.trim();
        if (fixed) {
            jdbc.sql("""
                    UPDATE mnt_request SET status = 'CLOSED', closed_at = :now, confirmed_fixed = TRUE, version = version + 1
                    WHERE id = :id
                    """).param("now", Timestamp.from(now)).param("id", r.id()).update();
            requests.event(r.id(), me, "STUDENT", "Fix confirmed by the student", note, false, now);
            reportOne.repaired(r);
        } else {
            jdbc.sql("""
                    UPDATE mnt_request SET status = :status, resolved_at = NULL, confirmed_fixed = FALSE,
                           reopen_count = reopen_count + 1, version = version + 1
                    WHERE id = :id
                    """).param("status", r.assigneeId() == null ? "SUBMITTED" : "ASSIGNED").param("id", r.id()).update();
            requests.event(r.id(), me, "STUDENT", "Reopened: not fixed yet", note, false, now);
            // A new deadline from now; the one in charge keeps it (R12).
            events.publishEvent(new MaintenanceReported(r.id(), r.code(), r.buildingId(), r.category(), r.urgency()));
        }
    }

    /** The student takes their own request back while nobody has started on it (R12). */
    @Transactional
    public void withdraw(String idOrCode) {
        long me = currentUser.require(Role.STUDENT).userId();
        RequestStore.Request r = visible(idOrCode, true);
        if (r.reporterId() != me || !r.source().equals("STUDENT")) {
            throw ApiException.forbidden("NOT_YOUR_REQUEST", "Only the student who reported it can withdraw a request.");
        }
        if (!Set.of("SUBMITTED", "ASSIGNED").contains(r.status())) {
            throw ApiException.conflict("REQUEST_STARTED", "Work on this request has started, so it can no longer be withdrawn.");
        }
        Instant now = Instant.now(clock);
        jdbc.sql("UPDATE mnt_request SET status = 'CLOSED', closed_at = :now, version = version + 1 WHERE id = :id")
                .param("now", Timestamp.from(now)).param("id", r.id()).update();
        requests.event(r.id(), me, "STUDENT", "Withdrawn by the student", null, false, now);
    }

    /**
     * A request the signed-in student follows: their own, or one the back office opened in the Room they live in (an
     * inspection finding), which any resident of the Room may confirm or reopen. Anyone else's is 404.
     */
    private RequestStore.Request visible(String idOrCode, boolean lock) {
        long me = currentUser.require(Role.STUDENT).userId();
        return requests.find(idOrCode, lock).filter(r -> r.reporterId() == me
                        || !r.source().equals("STUDENT") && audience.residentsOf(r.roomId()).contains(me))
                .orElseThrow(() -> ApiException.notFound("This Maintenance Request does not exist."));
    }

    private List<String> labels(String listKey) {
        return lookups.list(listKey).stream().map(Lookups.Lookup::label).toList();
    }

    String label(String listKey, String code) {
        return lookups.find(listKey, code).map(Lookups.Lookup::label).orElse(code);
    }
}
