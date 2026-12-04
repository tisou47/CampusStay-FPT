package vn.fpt.campusstay.service.assignment;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.common.file.FileLinks;
import vn.fpt.campusstay.common.file.FileStore;
import vn.fpt.campusstay.event.CheckOutDisputed;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Role;
import vn.fpt.campusstay.service.setting.Parameters;
import vn.fpt.campusstay.service.assignment.CheckOutChargeStore.Target;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.Charges;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.Dispute;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.MeterPhoto;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.StudentMeters;

/** The resident's own check-out: final meter readings, the declaration, and answers to the charges. */
@Service
public class MyCheckOut {

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final Parameters parameters;
    private final vn.fpt.campusstay.service.auth.UserDirectory users;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final FileLinks links;
    private final FileStore files;
    private final CheckOutChargeStore store;

    public MyCheckOut(JdbcClient jdbc, CurrentUser currentUser, Parameters parameters,
            vn.fpt.campusstay.service.auth.UserDirectory users, ApplicationEventPublisher events, Clock clock,
            FileLinks links, FileStore files, CheckOutChargeStore store) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.parameters = parameters;
        this.users = users;
        this.events = events;
        this.clock = clock;
        this.links = links;
        this.files = files;
        this.store = store;
    }

    // ---------------------------------------------------------------- student

    /** The student's own check-out charges (null when Staff recorded none yet) and shared damage to acknowledge. */
    @Transactional(readOnly = true)
    public Charges mine() {
        long me = currentUser.require(Role.STUDENT).userId();
        Optional<Long> allocation = jdbc.sql("""
                SELECT a.id FROM asg_allocation a LEFT JOIN asg_check_out c ON c.allocation_id = a.id
                WHERE a.student_id = :s AND (a.status = 'ACTIVE' OR c.status = 'COMPLETED')
                ORDER BY (a.status = 'ACTIVE' AND c.id IS NOT NULL) DESC, (a.status = 'ACTIVE') DESC, a.id DESC LIMIT 1
                """).param("s", me).query(Long.class).optional();
        // the current stay before an older completed check-out (BE-ASG-19)
        return allocation.map(id -> store.charges(store.targetOf(id))).orElse(null);
    }

    /** The student enters the Room's meter readings before checking out (until the check-out is completed). */
    @Transactional
    public Charges saveMyMeters(BigDecimal electricity, BigDecimal water) {
        long allocationId = myOpenAllocation();
        notSubmitted(allocationId);
        FieldErrors errors = new FieldErrors();
        errors.check(electricity == null || electricity.signum() >= 0, "electricity", "Enter a reading of 0 or more.");
        errors.check(water == null || water.signum() >= 0, "water", "Enter a reading of 0 or more.");
        errors.check(!parameters.boolValue("checkout.photos_required") || jdbc.sql("""
                SELECT count(*) FROM asg_furniture_report_photo WHERE allocation_id = :a AND furniture_item_id IS NULL
                """).param("a", allocationId).query(Long.class).single() > 0, "photo", "Add a photo of the meters.");
        errors.throwIfAny();
        jdbc.sql("""
                INSERT INTO asg_check_out_meter_report (allocation_id, electricity, water, updated_at)
                VALUES (:a, :e, :w, :now)
                ON CONFLICT (allocation_id) DO UPDATE SET
                    electricity = EXCLUDED.electricity, water = EXCLUDED.water, updated_at = EXCLUDED.updated_at
                """).param("a", allocationId).param("e", electricity).param("w", water)
                .param("now", Timestamp.from(Instant.now(clock))).update();
        return mine();
    }

    /** Adds a photo of the meters to the student's check-out readings. */
    @Transactional
    public MeterPhoto addMyMeterPhoto(String fileName, byte[] bytes) {
        long allocationId = myOpenAllocation();
        notSubmitted(allocationId);
        long already = jdbc.sql("""
                SELECT count(*) FROM asg_furniture_report_photo WHERE allocation_id = :a AND furniture_item_id IS NULL
                """).param("a", allocationId).query(Long.class).single();
        int max = parameters.intValue("handover.max_photos");
        if (already >= max) {
            throw FieldErrors.single("photo", "Add at most " + max + " photos per item.");
        }
        if (bytes == null || bytes.length == 0) {
            throw FieldErrors.single("photo", "Choose a photo.");
        }
        long me = currentUser.require(Role.STUDENT).userId();
        FileStore.StoredFile file = files.store("asg", fileName, bytes, FileStore.IMAGES, me);
        long id = jdbc.sql("""
                INSERT INTO asg_furniture_report_photo (allocation_id, furniture_item_id, file_id, taken_by, created_at)
                VALUES (:a, NULL, :f, :u, :now) RETURNING id
                """).param("a", allocationId).param("f", file.id()).param("u", me)
                .param("now", Timestamp.from(Instant.now(clock))).query(Long.class).single();
        return new MeterPhoto(String.valueOf(id), links.link(file.id()));
    }

    /** Removes a photo of the meters from the student's check-out readings. */
    @Transactional
    public void removeMyMeterPhoto(String photoId) {
        long allocationId = myOpenAllocation();
        notSubmitted(allocationId);
        long id;
        try {
            id = Long.parseLong(photoId == null ? "" : photoId.trim());
        } catch (NumberFormatException e) {
            throw ApiException.notFound("This photo does not exist.");
        }
        int deleted = jdbc.sql("""
                DELETE FROM asg_furniture_report_photo WHERE id = :id AND allocation_id = :a AND furniture_item_id IS NULL
                """).param("id", id).param("a", allocationId).update();
        if (deleted == 0) {
            throw ApiException.notFound("This photo does not exist.");
        }
    }

    /**
     * The student submits their check-out declaration: every item of their Bed and every shared item of the Room has a
     * photo, and the meter readings are entered with a photo (when {@code checkout.photos_required}). Final after this.
     */
    @Transactional
    public Charges submitMyDeclaration() {
        long allocationId = myOpenAllocation();
        notSubmitted(allocationId);
        Target t = store.targetOf(allocationId);
        boolean photos = parameters.boolValue("checkout.photos_required");
        long withoutPhoto = jdbc.sql("""
                SELECT count(*) FROM inv_furniture_item i JOIN inv_furniture_type ty ON ty.id = i.furniture_type_id
                WHERE i.room_id = :room AND i.status <> 'DISPOSED'
                  AND (ty.use_scope <> 'PERSONAL' OR i.bed_id IS NULL OR i.bed_id = :bed)
                  AND NOT EXISTS (SELECT 1 FROM asg_furniture_report_photo p
                                  WHERE p.allocation_id = :a AND p.furniture_item_id = i.id)
                """).param("room", t.roomId()).param("bed", t.bedId()).param("a", allocationId)
                .query(Long.class).single();
        StudentMeters meters = store.studentMeters(allocationId);
        FieldErrors errors = new FieldErrors();
        errors.check(!photos || withoutPhoto == 0, "items", "Add a photo of every item of your Bed and Room.");
        errors.check(meters.electricity() != null && meters.water() != null, "meters", "Enter the meter readings.");
        errors.check(!photos || !meters.photos().isEmpty(), "photo", "Add a photo of the meters.");
        errors.throwIfAny();
        jdbc.sql("INSERT INTO asg_check_out_declaration (allocation_id, submitted_at) VALUES (:a, :now)")
                .param("a", allocationId).param("now", Timestamp.from(Instant.now(clock))).update();
        return mine();
    }

    /** A submitted check-out declaration is final. */
    private void notSubmitted(long allocationId) {
        if (store.declarationSubmitted(allocationId) != null) {
            throw ApiException.conflict("DECLARATION_SUBMITTED",
                    "You have submitted your check-out declaration; it can no longer be changed.");
        }
    }

    /** The Allocation {@link #mine()} shows, while its check-out is not completed. */
    private long myOpenAllocation() {
        long me = currentUser.require(Role.STUDENT).userId();
        return jdbc.sql("""
                SELECT a.id FROM asg_allocation a LEFT JOIN asg_check_out c ON c.allocation_id = a.id
                WHERE a.student_id = :s AND a.status = 'ACTIVE' AND (c.id IS NULL OR c.status <> 'COMPLETED')
                ORDER BY (c.id IS NOT NULL) DESC, a.id DESC LIMIT 1
                """).param("s", me).query(Long.class).optional()
                .orElseThrow(() -> ApiException.notFound("You do not hold a Bed this Term."));
    }

    /**
     * The student does not agree with the charges Staff recorded: the items they mean and why. The Staff member who
     * recorded them is told; the student agrees once Staff have checked again and answered.
     */
    @Transactional
    public Charges disputeMine(List<String> itemIds, String reason) {
        AuthenticatedUser me = currentUser.require(Role.STUDENT);
        record Open(long checkOutId, long allocationId, Long staffId, Instant agreedAt, java.math.BigDecimal charge) {
        }
        Open o = jdbc.sql("""
                SELECT c.id, c.allocation_id, c.draft_by, c.student_agreed_at, c.damage_charge
                FROM asg_check_out c JOIN asg_allocation a ON a.id = c.allocation_id
                WHERE a.student_id = :s AND c.status <> 'COMPLETED'
                ORDER BY c.id DESC LIMIT 1 FOR UPDATE OF c
                """).param("s", me.userId())
                .query((rs, i) -> new Open(rs.getLong("id"), rs.getLong("allocation_id"),
                        rs.getObject("draft_by", Long.class),
                        rs.getTimestamp("student_agreed_at") == null ? null : rs.getTimestamp("student_agreed_at").toInstant(),
                        rs.getBigDecimal("damage_charge")))
                .optional()
                .orElseThrow(() -> ApiException.conflict("NOTHING_TO_DISPUTE", "Staff have not recorded your check-out yet."));
        if (o.agreedAt() != null) {
            throw ApiException.conflict("ALREADY_AGREED", "You have already agreed with these charges.");
        }
        Dispute last = store.dispute(o.allocationId());
        if (last != null && "Open".equals(last.status())) {
            throw ApiException.conflict("DISPUTE_OPEN", "Staff are already checking your disagreement.");
        }
        String text = reason == null ? "" : reason.trim();
        if (text.isEmpty()) {
            throw FieldErrors.single("reason", "Write why you do not agree.");
        }
        if (text.length() > 500) {
            throw FieldErrors.single("reason", "Keep the reason under 500 characters.");
        }
        Target t = store.targetOf(o.allocationId());
        long id = jdbc.sql("""
                INSERT INTO asg_check_out_dispute (allocation_id, reason, status, created_at)
                VALUES (:a, :r, 'OPEN', :now) RETURNING id
                """).param("a", o.allocationId()).param("r", text).param("now", Timestamp.from(Instant.now(clock)))
                .query(Long.class).single();
        for (String itemId : itemIds == null ? List.<String>of() : itemIds) {
            long item = StudentHandoverService.parseItem(itemId);
            jdbc.sql("""
                    INSERT INTO asg_check_out_dispute_item (dispute_id, furniture_item_id)
                    SELECT :d, i.id FROM inv_furniture_item i WHERE i.id = :i AND i.room_id = :room
                    ON CONFLICT DO NOTHING
                    """).param("d", id).param("i", item).param("room", t.roomId()).update();
        }
        if (o.staffId() != null) {
            String student = users.displayNames(List.of(me.userId())).getOrDefault(me.userId(), "");
            events.publishEvent(new CheckOutDisputed(o.staffId(), student, t.roomCode(), text));
        }
        return mine();
    }

    @Transactional
    public Charges agree() {
        long me = currentUser.require(Role.STUDENT).userId();
        if (jdbc.sql("""
                SELECT count(*) FROM asg_check_out_dispute d JOIN asg_allocation a ON a.id = d.allocation_id
                WHERE a.student_id = :s AND d.status = 'OPEN'
                """).param("s", me).query(Long.class).single() > 0) {
            throw ApiException.conflict("DISPUTE_OPEN", "Staff are checking your disagreement; agree once they answer.");
        }
        Long checkOutId = jdbc.sql("""
                SELECT c.id FROM asg_check_out c JOIN asg_allocation a ON a.id = c.allocation_id
                WHERE a.student_id = :s AND c.status <> 'COMPLETED' AND c.damage_charge IS NOT NULL
                ORDER BY c.id DESC LIMIT 1 FOR UPDATE OF c
                """).param("s", me).query(Long.class).optional()
                .orElseThrow(() -> ApiException.conflict("NOTHING_TO_AGREE", "Staff have not recorded your check-out yet."));
        jdbc.sql("UPDATE asg_check_out SET student_agreed_at = :now, version = version + 1 WHERE id = :id")
                .param("now", Timestamp.from(Instant.now(clock))).param("id", checkOutId).update();
        return mine();
    }

    /** The student confirms (or declines) damage to a shared item Staff attributed to them. */
    @Transactional
    public Charges answerClaim(String claimId, boolean acknowledge) {
        long me = currentUser.require(Role.STUDENT).userId();
        long id;
        try {
            id = Long.parseLong(claimId.trim());
        } catch (RuntimeException e) {
            throw ApiException.notFound("This damage record does not exist.");
        }
        int updated = jdbc.sql("""
                UPDATE asg_damage_claim c SET status = :s, answered_at = :now
                FROM asg_allocation a
                WHERE c.id = :id AND a.id = c.allocation_id AND a.student_id = :me AND c.status = 'PENDING'
                  AND c.due_at > :now
                """).param("s", acknowledge ? "ACKNOWLEDGED" : "DECLINED").param("now", Timestamp.from(Instant.now(clock)))
                .param("id", id).param("me", me).update();
        if (updated == 0) {
            throw ApiException.notFound("This damage record does not exist or can no longer be answered.");
        }
        return mine();
    }
}
