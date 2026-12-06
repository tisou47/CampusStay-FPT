package vn.fpt.campusstay.service.assignment;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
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
import vn.fpt.campusstay.service.setting.TermCatalog;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.service.assignment.CheckOutChargeStore.Target;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.Charges;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.MeterPhoto;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService.StudentMeters;

/**
 * The resident's own check-out (spec 2026-12-06 R1): the furniture declaration, a photo of each meter (electricity,
 * water) and the readings they show. Submitting it checks the student out and settles at once, with no Staff
 * confirmation; Staff verify afterwards.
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
    private final DeskService desk;
    private final CheckOutFurnitureService furniture;
    private final TermCatalog terms;

    public MyCheckOut(JdbcClient jdbc, CurrentUser currentUser, Parameters parameters,
            Clock clock, FileLinks links, FileStore files, CheckOutChargeStore store, DeskService desk,
            CheckOutFurnitureService furniture, TermCatalog terms) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.parameters = parameters;
        this.clock = clock;
        this.links = links;
        this.files = files;
        this.store = store;
        this.desk = desk;
        this.furniture = furniture;
        this.terms = terms;
    }

    // ---------------------------------------------------------------- student

    /** The student's own check-out charges (null when Staff recorded none yet) and shared damage to acknowledge. */
    @Transactional(readOnly = true)
    public Charges mine() {
        long me = currentUser.require(Role.STUDENT).userId();
        Optional<Long> allocation = jdbc.sql("""
                SELECT a.id FROM asg_allocation a LEFT JOIN asg_check_out c ON c.allocation_id = a.id
                WHERE a.student_id = :s AND (a.status = 'ACTIVE' OR c.status = 'COMPLETED')
                ORDER BY (a.status = 'ACTIVE' AND c.id IS NOT NULL) DESC, (a.status = 'ACTIVE') DESC,
                         (a.resident_at IS NOT NULL) DESC, a.id DESC LIMIT 1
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
     * The student submits their check-out declaration with the meter readings: every item of their Bed and every
     * shared item of the Room has a photo (when {@code checkout.photos_required}), both meters have a photo, and the
     * check-out is open. Checks them out and settles at once: their own item reports set the damage.
     */
    @Transactional
    public Charges submitMyDeclaration(BigDecimal electricity, BigDecimal water) {
        long me = currentUser.require(Role.STUDENT).userId();
        long allocationId = myOpenAllocation();
        // Lock before reading the state: a second submit (a double tap) waits and then finds the first one done.
        jdbc.sql("SELECT id FROM asg_allocation WHERE id = :a FOR UPDATE").param("a", allocationId).query(Long.class)
                .single();
        notSubmitted(allocationId);
        Target t = store.targetOf(allocationId);
        if (desk.nextTermBed(allocationId).filter(NextTermBeds.Next::sameRoom).isPresent()) {
            // A continuing resident keeps the Room: nothing to check out of. A mover checks out of the old Room.
            throw ApiException.conflict("NEXT_TERM_BED_HELD",
                    "You still hold a Bed for the next Term: you move or stay, you do not check out.");
        }
        checkOutOpen(allocationId, t.termId());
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
        errors.check(electricity == null || electricity.signum() >= 0, "electricity", "Enter the electricity reading.");
        errors.check(water == null || water.signum() >= 0, "water", "Enter the water reading.");
        errors.throwIfAny();
        jdbc.sql("INSERT INTO asg_check_out_declaration (allocation_id, submitted_at) VALUES (:a, :now)")
                .param("a", allocationId).param("now", Timestamp.from(Instant.now(clock))).update();
        List<CheckOutFurnitureService.Answer> answers = jdbc.sql("""
                SELECT furniture_item_id, condition, note FROM asg_furniture_report WHERE allocation_id = :a
                """).param("a", allocationId)
                .query((rs, i) -> new CheckOutFurnitureService.Answer(String.valueOf(rs.getLong("furniture_item_id")),
                        rs.getString("condition"), rs.getString("note"), null, null))
                .list();
        // The readings are checked by the settlement against the last closed month (spec R1), not here. Furniture
        // Staff already recorded for this check-out stands: the student's report does not replace it.
        boolean recorded = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM asg_check_out_damage d JOIN asg_check_out c ON c.id = d.check_out_id
                               WHERE c.allocation_id = :a)
                """).param("a", allocationId).query(Boolean.class).single();
        if (!recorded) {
            furniture.recordAs(t, answers, null, null, me);
        }
        desk.checkOutOwn(allocationId,
                new DeskService.CheckOutCommand(electricity, water, answers.isEmpty(), null, null, null), me);
        return store.charges(t);
    }

    /**
     * Check-out opens when the next Term's remaining fees are due (spec R1); a student whose stay a Manager ends
     * checks out any time before their move-out day. No next Term with a fee deadline yet: not open.
     */
    private void checkOutOpen(long allocationId, long termId) {
        boolean terminated = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM asg_termination
                               WHERE allocation_id = :a AND status IN ('NOTICE_SENT', 'OVERDUE'))
                """).param("a", allocationId).query(Boolean.class).single();
        if (terminated) {
            return;
        }
        Instant now = Instant.now(clock);
        Instant opens = terms.renewals().stream().filter(r -> r.previousTermId() == termId && r.feesDueAt() != null)
                .map(TermCatalog.Renewal::feesDueAt).findFirst()
                .orElseThrow(() -> ApiException.conflict("CHECK_OUT_NOT_OPEN", "Check-out is not open yet."));
        if (now.isBefore(opens)) {
            LocalDate day = opens.atZone(TimeConfig.CAMPUS_ZONE).toLocalDate();
            throw ApiException.conflict("CHECK_OUT_NOT_OPEN",
                    "Check-out opens on " + DateTimeFormatter.ofPattern("dd/MM/yyyy").format(day) + ".");
        }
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
                -- A mover resident in both Rooms on the release day checks out of the earlier Term's first.
                ORDER BY (c.id IS NOT NULL) DESC, (a.resident_at IS NOT NULL) DESC,
                         EXISTS (SELECT 1 FROM asg_allocation o WHERE o.student_id = a.student_id
                                 AND o.status = 'ACTIVE' AND o.term_id > a.term_id) DESC, a.id DESC LIMIT 1
                """).param("s", me).query(Long.class).optional()
                .orElseThrow(() -> ApiException.notFound("You do not hold a Bed this Term."));
    }
}
