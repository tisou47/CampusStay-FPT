package vn.fpt.campusstay.service.assignment;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;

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
import vn.fpt.campusstay.service.assignment.CheckOutChargeStore.Target;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.Charges;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.MeterPhoto;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.StudentMeters;

/**
 * The resident's own check-out: the furniture declaration and a photo of each meter (electricity, water), sent to
 * Staff with the declaration. The student does not type the readings (Staff read them from the photos) and is not
 * asked to agree with the charges: Staff check the Room and confirm the check-out, and the student is told the
 * settlement.
 */
@Service
public class MyCheckOut {

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final Parameters parameters;
    private final Clock clock;
    private final FileLinks links;
    private final FileStore files;
    private final CheckOutChargeStore store;

    public MyCheckOut(JdbcClient jdbc, CurrentUser currentUser, Parameters parameters,
            Clock clock, FileLinks links, FileStore files, CheckOutChargeStore store) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.parameters = parameters;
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

    /**
     * The student sends the photo of one meter ({@code ELECTRICITY} or {@code WATER}); taking it again replaces the
     * previous one. Until the declaration is submitted.
     */
    @Transactional
    public MeterPhoto addMyMeterPhoto(String meter, String fileName, byte[] bytes) {
        String kind = meter == null ? "" : meter.trim().toUpperCase(Locale.ROOT);
        if (!kind.equals("ELECTRICITY") && !kind.equals("WATER")) {
            throw FieldErrors.single("meter", "Choose the electricity or the water meter.");
        }
        long allocationId = myOpenAllocation();
        notSubmitted(allocationId);
        if (bytes == null || bytes.length == 0) {
            throw FieldErrors.single("photo", "Choose a photo.");
        }
        long me = currentUser.require(Role.STUDENT).userId();
        FileStore.StoredFile file = files.store("asg", fileName, bytes, FileStore.IMAGES, me);
        jdbc.sql("""
                DELETE FROM asg_furniture_report_photo
                WHERE allocation_id = :a AND furniture_item_id IS NULL AND (meter = :m OR meter IS NULL)
                """).param("a", allocationId).param("m", kind).update();
        Instant now = Instant.now(clock);
        long id = jdbc.sql("""
                INSERT INTO asg_furniture_report_photo (allocation_id, furniture_item_id, file_id, taken_by, created_at,
                                                        meter)
                VALUES (:a, NULL, :f, :u, :now, :m) RETURNING id
                """).param("a", allocationId).param("f", file.id()).param("u", me)
                .param("now", Timestamp.from(now)).param("m", kind).query(Long.class).single();
        return new MeterPhoto(String.valueOf(id), links.link(file.id()),
                kind.equals("ELECTRICITY") ? "Electricity" : "Water", now);
    }

    /**
     * The student submits their check-out declaration: every item of their Bed and every shared item of the Room has a
     * photo (when {@code checkout.photos_required}), and the electricity and water meters each have a photo. Final
     * after this: Staff check the Room against it and read the meters from the photos.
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
        errors.check(meters.electricity() != null, "electricity", "Take a photo of the electricity meter.");
        errors.check(meters.water() != null, "water", "Take a photo of the water meter.");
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
}
