package vn.fpt.campusstay.service.maintenance;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Permission;
import vn.fpt.campusstay.common.file.FileLinks;
import vn.fpt.campusstay.common.file.FileStore;
import vn.fpt.campusstay.service.setting.Parameters;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.service.maintenance.InspectionRunService.Photo;
import vn.fpt.campusstay.service.maintenance.InspectionRunStore.RoomRow;
import vn.fpt.campusstay.service.maintenance.InspectionRunStore.Run;

/** Photos of a check that failed. */
@Service
public class InspectionPhotos {

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final FileStore files;
    private final FileLinks links;
    private final Parameters parameters;
    private final InspectionRunStore store;

    public InspectionPhotos(JdbcClient jdbc, CurrentUser currentUser, FileStore files, FileLinks links,
            Parameters parameters, InspectionRunStore store) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.files = files;
        this.links = links;
        this.parameters = parameters;
        this.store = store;
    }

    /**
     * A photo of a Room of an open run: of a furniture check ({@code itemId} "furniture-<id>") or, without it, of
     * the meters; at most {@code handover.max_photos} each, JPEG or PNG.
     */
    @Transactional
    public Photo addPhoto(String id, String roomCode, String itemId, String fileName, byte[] bytes) {
        AuthenticatedUser me = currentUser.require(Permission.PROCESS_MAINTENANCE);
        Run run = store.run(id, true);
        InspectionRunStore.open(run);
        RoomRow room = store.room(run, roomCode);
        String key = null;
        if (itemId != null && !itemId.isBlank()) {
            String value = itemId.trim();
            boolean known = store.checks(room.roomId(), true).stream()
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
        return new Photo(String.valueOf(photoId), key == null ? null : InspectionRunStore.checkId(key), links.link(file.id()));
    }

    /** Removes a photo of a Room of an open run. */
    @Transactional
    public void removePhoto(String id, String roomCode, String photoId) {
        currentUser.require(Permission.PROCESS_MAINTENANCE);
        Run run = store.run(id, true);
        InspectionRunStore.open(run);
        RoomRow room = store.room(run, roomCode);
        long photo = InspectionScheduleService.parse(photoId)
                .orElseThrow(() -> ApiException.notFound("This photo does not exist."));
        int deleted = jdbc.sql("DELETE FROM mnt_inspection_photo WHERE id = :id AND inspection_room_id = :r")
                .param("id", photo).param("r", room.id()).update();
        if (deleted == 0) {
            throw ApiException.notFound("This photo does not exist.");
        }
    }
}
