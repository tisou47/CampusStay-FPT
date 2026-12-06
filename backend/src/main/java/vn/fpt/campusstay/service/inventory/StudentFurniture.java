package vn.fpt.campusstay.service.inventory;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.common.file.FileLinks;
import vn.fpt.campusstay.common.file.FileStore;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Role;
import vn.fpt.campusstay.service.setting.Parameters;
import vn.fpt.campusstay.service.inventory.FurnitureService.MyFurniture;
import vn.fpt.campusstay.service.inventory.FurnitureService.ReportPhoto;
import vn.fpt.campusstay.service.inventory.FurnitureService.RoomItem;

/** The furniture of the resident's Room and their report of its condition at check-out. */
@Service
public class StudentFurniture {

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final BedOccupancy occupancy;
    private final Clock clock;
    private final FileStore files;
    private final FileLinks links;
    private final Parameters parameters;

    public StudentFurniture(JdbcClient jdbc, CurrentUser currentUser, BedOccupancy occupancy, Clock clock,
            FileStore files, FileLinks links, Parameters parameters) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.occupancy = occupancy;
        this.clock = clock;
        this.files = files;
        this.links = links;
        this.parameters = parameters;
    }

    /** The furniture of the Room where the student holds a Bed now, with any stay-time damage/missing reports. */
    @Transactional(readOnly = true)
    public MyFurniture mine() {
        currentUser.require(Role.STUDENT);
        BedOccupancy.Stay stay = occupancy.currentStay(currentUser.id())
                .orElseThrow(() -> ApiException.notFound("You do not hold a Bed this Term."));
        record Room(long id, String code) {
        }
        Room room = jdbc.sql("SELECT r.id, r.code FROM inv_bed b JOIN inv_room r ON r.id = b.room_id WHERE b.id = :bed")
                .param("bed", stay.bedId()).query((rs, i) -> new Room(rs.getLong("id"), rs.getString("code"))).single();
        Long allocId = stay.allocationId(); // the current stay, not a next-Term Allocation (BE-OPS-01)
        record Report(String condition, String note, Instant at) {
        }
        Map<Long, Report> reports = new HashMap<>();
        if (allocId != null) {
            jdbc.sql("""
                    SELECT furniture_item_id, condition, note, updated_at
                    FROM asg_furniture_report WHERE allocation_id = :a
                    """).param("a", allocId)
                    .query((rs, i) -> Map.entry(rs.getLong("furniture_item_id"),
                            new Report(rs.getString("condition"), rs.getString("note"),
                                    rs.getTimestamp("updated_at").toInstant())))
                    .list().forEach(e -> reports.put(e.getKey(), e.getValue()));
        }
        Map<Long, List<ReportPhoto>> photos = allocId == null ? Map.of() : reportPhotos(allocId);
        record Raw(long id, String assetCode, String type, String typeVi, String status, Long bedId, String bedLabel,
                boolean personal, String condition) {
        }
        // A spare Staff brought from the store in place of a damaged or missing item: the open request of the item it
        // replaced, so the Room shows why its old item is gone (it is repaired in the store).
        Map<Long, String> replacedFor = new HashMap<>();
        jdbc.sql("""
                SELECT DISTINCT ON (hi.spare_item_id) hi.spare_item_id, r.code
                FROM asg_handover_item hi
                JOIN inv_furniture_item s ON s.id = hi.spare_item_id AND s.room_id = :room
                JOIN mnt_request r ON r.furniture_item_id = hi.furniture_item_id AND r.status NOT IN ('RESOLVED', 'CLOSED')
                ORDER BY hi.spare_item_id, r.id DESC
                """).param("room", room.id())
                .query((rs, i) -> Map.entry(rs.getLong(1), rs.getString(2))).list()
                .forEach(e -> replacedFor.put(e.getKey(), e.getValue()));
        // The item's open repair (a Worn item stays In use while it waits, user decision 27/11/2026, so the student sees
        // its condition and the request beside the status).
        record Repair(String code, String status) {
        }
        Map<Long, Repair> repairs = new HashMap<>();
        jdbc.sql("""
                SELECT DISTINCT ON (r.furniture_item_id) r.furniture_item_id, r.code, r.status
                FROM mnt_request r JOIN inv_furniture_item i ON i.id = r.furniture_item_id AND i.room_id = :room
                WHERE r.status IN ('SUBMITTED', 'ASSIGNED', 'IN_PROGRESS')
                ORDER BY r.furniture_item_id, r.id DESC
                """).param("room", room.id())
                .query((rs, i) -> Map.entry(rs.getLong(1), new Repair(rs.getString(2), switch (rs.getString(3)) {
                    case "SUBMITTED" -> "Submitted";
                    case "ASSIGNED" -> "Assigned";
                    default -> "In progress";
                }))).list().forEach(e -> repairs.put(e.getKey(), e.getValue()));
        List<RoomItem> items = jdbc.sql("""
                SELECT i.id, i.asset_code, t.name, t.name_vi, i.status, i.condition, i.bed_id, b.label AS bed_label,
                       (t.use_scope = 'PERSONAL') AS personal
                FROM inv_furniture_item i
                JOIN inv_furniture_type t ON t.id = i.furniture_type_id
                LEFT JOIN inv_bed b ON b.id = i.bed_id
                WHERE i.room_id = :room AND i.status <> 'DISPOSED'
                ORDER BY t.sort_order, i.asset_code
                """).param("room", room.id())
                .query((rs, i) -> new Raw(rs.getLong("id"), rs.getString("asset_code"), rs.getString("name"),
                        rs.getString("name_vi"), FurnitureService.STATUSES.getOrDefault(rs.getString("status"), rs.getString("status")),
                        rs.getObject("bed_id", Long.class), rs.getString("bed_label"), rs.getBoolean("personal"),
                        rs.getString("condition")))
                .list().stream().map(r -> {
                    Report rep = reports.get(r.id());
                    boolean reportable = !r.personal() || r.bedId() == null || r.bedId().equals(stay.bedId());
                    String repCond = rep == null ? null : switch (rep.condition()) {
                        case "WORN" -> "Worn";
                        case "DAMAGED" -> "Damaged";
                        case "MISSING" -> "Missing";
                        default -> rep.condition();
                    };
                    return new RoomItem("furniture-" + r.id(), r.assetCode(), r.type(), r.typeVi(), r.status(),
                            r.bedLabel(), r.personal(), reportable, repCond, rep == null ? null : rep.note(),
                            rep == null ? null : rep.at(), photos.getOrDefault(r.id(), List.of()),
                            replacedFor.get(r.id()), conditionLabel(r.condition()),
                            repairs.containsKey(r.id()) ? repairs.get(r.id()).code() : null,
                            repairs.containsKey(r.id()) ? repairs.get(r.id()).status() : null);
                }).toList();
        return new MyFurniture(room.code(), items);
    }

    /** Student declares or updates a furniture item's worn/damaged/missing state during their stay (or clears with Good). */
    @Transactional
    public MyFurniture report(String itemId, String condition, String note) {
        currentUser.require(Role.STUDENT);
        BedOccupancy.Stay stay = occupancy.currentStay(currentUser.id())
                .orElseThrow(() -> ApiException.notFound("You do not hold a Bed this Term."));
        long allocId = stay.allocationId(); // the current stay, not a next-Term Allocation (BE-OPS-01)
        long id = ownItem(stay, itemId);
        notSubmitted(allocId);
        String code = condition == null || condition.isBlank() ? "GOOD" : switch (condition.trim().toUpperCase(Locale.ROOT)) {
            case "GOOD" -> "GOOD";
            case "WORN" -> "WORN";
            case "DAMAGED" -> "DAMAGED";
            case "MISSING" -> "MISSING";
            default -> throw FieldErrors.single("condition", "Choose Good, Worn, Damaged or Missing.");
        };
        if ("GOOD".equals(code)) {
            // the photos stay: at check-out every item is photographed, Good ones too
            jdbc.sql("DELETE FROM asg_furniture_report WHERE allocation_id = :a AND furniture_item_id = :i")
                    .param("a", allocId).param("i", id).update();
            return mine();
        }
        String text = note == null || note.isBlank() ? null : note.trim();
        if (text != null && text.length() > 300) {
            throw FieldErrors.single("note", "Keep the note under 300 characters.");
        }
        if (parameters.boolValue("checkout.photos_required") && jdbc.sql("""
                SELECT count(*) FROM asg_furniture_report_photo WHERE allocation_id = :a AND furniture_item_id = :i
                """).param("a", allocId).param("i", id).query(Long.class).single() == 0) {
            throw FieldErrors.single("photo", "Add a photo of this item.");
        }
        Instant now = Instant.now(clock);
        jdbc.sql("""
                INSERT INTO asg_furniture_report (allocation_id, furniture_item_id, condition, note, reported_at, updated_at)
                VALUES (:a, :i, :c, :n, :now, :now)
                ON CONFLICT (allocation_id, furniture_item_id) DO UPDATE SET
                    condition = EXCLUDED.condition,
                    note = EXCLUDED.note,
                    updated_at = EXCLUDED.updated_at
                """).param("a", allocId).param("i", id).param("c", code).param("n", text)
                .param("now", Timestamp.from(now)).update();
        return mine();
    }

    /** Adds a photo to the student's declaration of an item (worn, damaged or missing) of their Room. */
    @Transactional
    public ReportPhoto addReportPhoto(String itemId, String fileName, byte[] bytes) {
        currentUser.require(Role.STUDENT);
        BedOccupancy.Stay stay = occupancy.currentStay(currentUser.id())
                .orElseThrow(() -> ApiException.notFound("You do not hold a Bed this Term."));
        long allocId = stay.allocationId();
        long id = ownItem(stay, itemId);
        notSubmitted(allocId);
        long already = jdbc.sql("""
                SELECT count(*) FROM asg_furniture_report_photo WHERE allocation_id = :a AND furniture_item_id = :i
                """).param("a", allocId).param("i", id).query(Long.class).single();
        int max = parameters.intValue("handover.max_photos");
        if (already >= max) {
            throw FieldErrors.single("photo", "Add at most " + max + " photos per item.");
        }
        if (bytes == null || bytes.length == 0) {
            throw FieldErrors.single("photo", "Choose a photo.");
        }
        FileStore.StoredFile file = files.store("asg", fileName, bytes, FileStore.IMAGES, currentUser.id());
        long photoId = jdbc.sql("""
                INSERT INTO asg_furniture_report_photo (allocation_id, furniture_item_id, file_id, taken_by, created_at)
                VALUES (:a, :i, :f, :u, :now) RETURNING id
                """).param("a", allocId).param("i", id).param("f", file.id()).param("u", currentUser.id())
                .param("now", Timestamp.from(Instant.now(clock))).query(Long.class).single();
        return new ReportPhoto(String.valueOf(photoId), links.link(file.id()));
    }

    /** Removes a photo of the student's declaration. */
    @Transactional
    public void removeReportPhoto(String photoId) {
        currentUser.require(Role.STUDENT);
        BedOccupancy.Stay stay = occupancy.currentStay(currentUser.id())
                .orElseThrow(() -> ApiException.notFound("You do not hold a Bed this Term."));
        long id;
        try {
            id = Long.parseLong(photoId == null ? "" : photoId.trim());
        } catch (NumberFormatException e) {
            throw ApiException.notFound("This photo does not exist.");
        }
        notSubmitted(stay.allocationId());
        int deleted = jdbc.sql("DELETE FROM asg_furniture_report_photo WHERE id = :id AND allocation_id = :a")
                .param("id", id).param("a", stay.allocationId()).update();
        if (deleted == 0) {
            throw ApiException.notFound("This photo does not exist.");
        }
    }

    /** A submitted check-out declaration is final. */
    private void notSubmitted(long allocationId) {
        if (jdbc.sql("SELECT count(*) FROM asg_check_out_declaration WHERE allocation_id = :a").param("a", allocationId)
                .query(Long.class).single() > 0) {
            throw ApiException.conflict("DECLARATION_SUBMITTED",
                    "You have submitted your check-out declaration; it can no longer be changed.");
        }
    }

    /** The photos of an Allocation's declarations by item, oldest first. */
    private Map<Long, List<ReportPhoto>> reportPhotos(long allocationId) {
        Map<Long, List<ReportPhoto>> photos = new HashMap<>();
        jdbc.sql("""
                SELECT id, furniture_item_id, file_id FROM asg_furniture_report_photo
                WHERE allocation_id = :a AND furniture_item_id IS NOT NULL ORDER BY id
                """).param("a", allocationId)
                .query((rs, i) -> Map.entry(rs.getLong("furniture_item_id"),
                        new ReportPhoto(String.valueOf(rs.getLong("id")), links.link(rs.getLong("file_id")))))
                .list().forEach(e -> photos.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
        return photos;
    }

    /** The id of an item of the student's Bed or a shared item of their Room ({@code furniture-<id>}). */
    private long ownItem(BedOccupancy.Stay stay, String itemId) {
        String rawId = itemId == null ? "" : itemId.trim().replaceFirst("^furniture-", "");
        long id;
        try {
            id = Long.parseLong(rawId);
        } catch (NumberFormatException e) {
            throw FieldErrors.single("itemId", "Choose an item of your room.");
        }
        record TargetItem(long roomId, Long bedId, boolean personal) {
        }
        Long myRoomId = jdbc.sql("SELECT room_id FROM inv_bed WHERE id = :b").param("b", stay.bedId())
                .query(Long.class).single();
        TargetItem item = jdbc.sql("""
                SELECT i.room_id, i.bed_id, (t.use_scope = 'PERSONAL') AS personal
                FROM inv_furniture_item i JOIN inv_furniture_type t ON t.id = i.furniture_type_id
                WHERE i.id = :id AND i.status <> 'DISPOSED'
                """).param("id", id).query((rs, i) -> new TargetItem(rs.getLong("room_id"),
                        rs.getObject("bed_id", Long.class), rs.getBoolean("personal")))
                .optional().orElseThrow(() -> FieldErrors.single("itemId", "Choose an item of your room."));
        if (item.roomId() != myRoomId || (item.personal() && item.bedId() != null && !item.bedId().equals(stay.bedId()))) {
            throw FieldErrors.single("itemId", "You can only declare items of your bed or shared items of your room.");
        }
        return id;
    }

    private static String conditionLabel(String code) {
        if (code == null) {
            return "Good";
        }
        return switch (code) {
            case "WORN" -> "Worn";
            case "DAMAGED" -> "Damaged";
            case "MISSING" -> "Missing";
            default -> "Good";
        };
    }
}
