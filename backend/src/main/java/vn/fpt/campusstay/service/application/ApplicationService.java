package vn.fpt.campusstay.service.application;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;
import vn.fpt.campusstay.event.ApplicationCreated;
import vn.fpt.campusstay.event.NotPlacedExpired;
import vn.fpt.campusstay.event.NotPlacedReminder;
import vn.fpt.campusstay.event.ApplicationSubmitted;
import vn.fpt.campusstay.event.RoommateInvited;
import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.Role;
import vn.fpt.campusstay.service.auth.UserDirectory;
import vn.fpt.campusstay.service.billing.Billing;
import vn.fpt.campusstay.event.AllocationForfeited;
import vn.fpt.campusstay.event.PaymentClaimRejected;
import vn.fpt.campusstay.event.PaymentConfirmed;
import vn.fpt.campusstay.service.setting.Catalog;
import vn.fpt.campusstay.service.setting.FeePolicy;
import vn.fpt.campusstay.service.setting.Lookups;
import vn.fpt.campusstay.service.setting.Parameters;
import vn.fpt.campusstay.service.setting.TermCatalog;
import vn.fpt.campusstay.dto.setting.TermSummary;
import vn.fpt.campusstay.exception.ApiException;
import vn.fpt.campusstay.exception.FieldErrors;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.repository.application.ApplicationStore;

/**
 * The Application lifecycle up to submission (S2): create with a Deposit Invoice,
 * roommate invitation and its answer, Deposit payment, cancellation and expiry.
 * <p>Pairs (OI-03): the inviter applies and pays; the invited student accepts
 * within {@code roommateHours} and pays their own Deposit. Whoever pays first
 * waits as {@code Awaiting Roommate}; both reach the office ({@code Submitted})
 * when both have paid. A declined, expired or cancelled partner turns the other
 * Application into "matched automatically".
 */
@Service
public class ApplicationService {

    public record Preferences(String region, String semester, String major) {
    }

    public record Roommate(String mode, String studentCode, Preferences preferences) {
    }

    public record Contact(String phone, String email, String emergencyName, String relationship,
            String emergencyPhone) {
    }

    public record Consent(Boolean matching, Boolean rules) {
    }

    /** @param stayTerms stay length (1 to the student's maximum); null = 1 */
    public record CreateCommand(Long termId, Long roomTypeId, Long roomClassId, Roommate roommate, Contact contact,
            Consent consent, Integer stayTerms) {
    }

    public record Created(String id, String depositInvoiceId, Instant depositDueAt) {
    }

    public record RoommateCheck(boolean valid, int checksLeft) {
    }

    public record Responded(String applicationId, String depositInvoiceId) {
    }

    /** The Round-2 form of a Not-placed student: every field may change (spec 2026-12-04 D6). */
    public record Round2Choice(Long roomTypeId, Long roomClassId, Preferences preferences) {
    }

    /** @param depositPaid carried over from Round 1; the Balance is {@code termPrice} minus it */
    public record MovedToRound2(String applicationId, long termPrice, long depositPaid) {
    }

    /** A waitlisted Application is withdrawn instead, with a full refund (Round2Service.withdraw). */
    private static final Set<String> CANCELLABLE = Set.of("AWAITING_ROOMMATE", "AWAITING_DEPOSIT", "SUBMITTED",
            "UNDER_REVIEW", "APPROVED");
    private static final String UNUSABLE_CODE = "This student code cannot be used. Check it and try again, "
            + "or choose Match me automatically.";

    private final JdbcClient jdbc;
    private final ApplicationStore applications;
    private final EligibilityService eligibility;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final TermCatalog terms;
    private final Catalog catalog;
    private final FeePolicy fees;
    private final Lookups lookups;
    private final Parameters parameters;
    private final Billing billing;
    private final ApplicationEventPublisher events;
    private final JsonMapper json;
    private final Clock clock;
    private final NoBedRefunds noBed;

    public ApplicationService(JdbcClient jdbc, ApplicationStore applications, EligibilityService eligibility,
            CurrentUser currentUser, UserDirectory users, TermCatalog terms, Catalog catalog, FeePolicy fees,
            Lookups lookups, Parameters parameters, Billing billing, ApplicationEventPublisher events, JsonMapper json,
            Clock clock, NoBedRefunds noBed) {
        this.noBed = noBed;
        this.jdbc = jdbc;
        this.applications = applications;
        this.eligibility = eligibility;
        this.currentUser = currentUser;
        this.users = users;
        this.terms = terms;
        this.catalog = catalog;
        this.fees = fees;
        this.lookups = lookups;
        this.parameters = parameters;
        this.billing = billing;
        this.events = events;
        this.json = json;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- roommate code check

    /**
     * Privacy-safe check (architecture §8.4): the same answer for every code that
     * cannot be used, and a limited number of checks per Term.
     */
    @Transactional
    public RoommateCheck checkRoommate(Long termId, String studentCode) {
        AuthenticatedUser me = currentUser.require(Role.STUDENT);
        TermSummary term = openTerm(termId);
        int limit = parameters.intValue("application.roommate_check_attempts");
        // one check at a time per student, so parallel requests cannot pass the limit (BE-APP-BIL-16)
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('app_roommate_check'), :student::int)")
                .param("student", (int) me.userId()).query((rs, i) -> 1).list();
        int used = jdbc.sql("SELECT count(*) FROM app_roommate_check WHERE term_id = :term AND student_id = :student")
                .param("term", term.id()).param("student", me.userId()).query(Integer.class).single();
        if (used >= limit) {
            throw ApiException.tooManyRequests("ROOMMATE_CHECKS_EXHAUSTED",
                    "You have used all roommate code checks for this Term. Choose Match me automatically.");
        }
        boolean valid = usablePartner(me.userId(), term, studentCode).isPresent();
        jdbc.sql("INSERT INTO app_roommate_check (term_id, student_id, valid, at) VALUES (:term, :student, :valid, :at)")
                .param("term", term.id()).param("student", me.userId()).param("valid", valid)
                .param("at", Timestamp.from(Instant.now(clock))).update();
        return new RoommateCheck(valid, limit - used - 1);
    }

    /** An enrolled student of the same gender, not yourself, without an Application or pending invitation this Term. */
    private Optional<UserDirectory.StudentProfile> usablePartner(long me, TermSummary term, String studentCode) {
        UserDirectory.StudentProfile mine = users.studentProfile(me).orElseThrow();
        return users.studentByCode(studentCode)
                .filter(p -> p.userId() != me)
                .filter(p -> p.enrollmentStatus().equals("ENROLLED"))
                .filter(p -> p.gender().equals(mine.gender()))
                .filter(p -> applications.live(p.userId(), term.id()).isEmpty())
                .filter(p -> jdbc.sql("""
                        SELECT count(*) FROM app_roommate_invitation
                        WHERE term_id = :term AND invitee_student_id = :student AND status = 'PENDING'
                        """).param("term", term.id()).param("student", p.userId()).query(Long.class).single() == 0);
    }

    // ---------------------------------------------------------------- create

    @Transactional
    public Created create(CreateCommand cmd) {
        AuthenticatedUser me = currentUser.require(Role.STUDENT);
        TermSummary term = openTerm(cmd.termId());
        EligibilityService.Result check = eligibility.check(me.userId(), term);
        if (!check.eligible()) {
            throw ApiException.conflict("NOT_ELIGIBLE", "You cannot apply for " + term.name() + ". " + check.reasons());
        }

        FieldErrors errors = new FieldErrors();
        Catalog.RoomTypeInfo type = roomType(cmd.roomTypeId(), errors);
        Catalog.RoomClassInfo roomClass = roomClass(term, type, cmd.roomClassId(), errors);

        Roommate roommate = cmd.roommate();
        String mode = roommate == null || roommate.mode() == null ? "auto"
                : roommate.mode().trim().toLowerCase(Locale.ROOT);
        errors.check(mode.equals("auto") || mode.equals("invite"), "roommate",
                "Choose Invite a roommate or Match me automatically.");
        boolean invite = mode.equals("invite");
        if (invite && type != null && !type.mutual()) {
            errors.add("roommate", "You can invite a roommate only for a 2-bed Room Type.");
        }
        Map<String, String> preferences = invite || roommate == null ? null
                : preferences(type, roommate.preferences(), errors);
        Map<String, String> given = contact(cmd.contact(), errors);
        int stayTerms = stayTerms(cmd.stayTerms(), me.userId(), errors);
        Consent consent = cmd.consent();
        errors.check(consent != null && Boolean.TRUE.equals(consent.matching()) && Boolean.TRUE.equals(consent.rules()),
                "consent", "Tick both consent boxes to apply.");
        errors.throwIfAny();

        UserDirectory.StudentProfile partner = null;
        if (invite) {
            partner = usablePartner(me.userId(), term, roommate.studentCode())
                    .orElseThrow(() -> FieldErrors.single("roommate", UNUSABLE_CODE));
        }
        long termPrice = fees.termPrice(term.id(), type.id(), roomClass.id())
                .orElseThrow(() -> FieldErrors.single("roomClassId", "This Room Type and Room Class are not offered."));
        long deposit = fees.deposit(term.id(), termPrice);
        Instant now = Instant.now(clock);
        Instant depositDueAt = byClose(term, now, Duration.ofHours(term.depositWindowHours()));

        UserDirectory.StudentProfile student = users.studentProfile(me.userId()).orElseThrow();
        Map<String, String> contact = given != null ? given : profileContact(student);
        NewApplication created = insert(term, student, type.id(), roomClass.id(), termPrice, roomClass.surchargeRate(),
                deposit, invite ? "INVITE" : "AUTO", preferences, contact, depositDueAt, null, stayTerms);
        Billing.IssuedInvoice invoice = billing.issueDeposit(new Billing.DepositRequest(term.id(), me.userId(),
                created.id(), created.code(), termPrice, deposit, depositDueAt));
        applications.event(created.id(), "AWAITING_DEPOSIT", "Application created", null, me.userId());
        if (given != null) {
            users.saveStudentContact(me.userId(), or(contact.get("phone"), student.phone()),
                    or(contact.get("emergencyName"), student.emergencyName()),
                    lookups.find("RELATIONSHIP", contact.get("relationship")).map(Lookups.Lookup::code)
                            .orElse(student.emergencyRelationship()),
                    or(contact.get("emergencyPhone"), student.emergencyPhone()));
        }
        if (invite) {
            Instant expires = byClose(term, now, Duration.ofHours(term.roommateHours()));
            long invitationId = jdbc.sql("""
                    INSERT INTO app_roommate_invitation (term_id, inviter_application_id, invitee_student_id, expires_at,
                                                         created_at)
                    VALUES (:term, :app, :invitee, :expires, :now) RETURNING id
                    """)
                    .param("term", term.id()).param("app", created.id()).param("invitee", partner.userId())
                    .param("expires", Timestamp.from(expires)).param("now", Timestamp.from(now))
                    .query(Long.class).single();
            applications.event(created.id(), "AWAITING_DEPOSIT", "Roommate invitation sent", null, me.userId());
            events.publishEvent(new RoommateInvited(invitationId, partner.userId(), me.name(), type.name(), term.name(),
                    expires));
        }
        events.publishEvent(new ApplicationCreated(created.id(), created.code(), me.userId(), term.name(), deposit,
                depositDueAt, invoice.code()));
        return new Created(created.code(), invoice.code(), depositDueAt);
    }

    private record NewApplication(long id, String code) {
    }

    private Catalog.RoomTypeInfo roomType(Long roomTypeId, FieldErrors errors) {
        Catalog.RoomTypeInfo type = roomTypeId == null ? null : catalog.roomTypes().stream()
                .filter(t -> t.id() == roomTypeId && t.active()).findFirst().orElse(null);
        errors.check(type != null, "roomTypeId", "Choose a Room Type.");
        return type;
    }

    private Catalog.RoomClassInfo roomClass(TermSummary term, Catalog.RoomTypeInfo type, Long roomClassId,
            FieldErrors errors) {
        Catalog.RoomClassInfo roomClass = roomClassId == null ? null : catalog.roomClasses().stream()
                .filter(c -> c.id() == roomClassId && c.active()).findFirst().orElse(null);
        errors.check(roomClass != null, "roomClassId", "Choose a Room Class.");
        if (type != null && roomClass != null) {
            errors.check(terms.rooms(term.id()).offers(type.id(), roomClass.id()), "roomClassId",
                    "This Room Type and Room Class are not offered.");
        }
        return roomClass;
    }

    /** Matching preferences count only for a 2-bed Room Type; null otherwise. */
    private Map<String, String> preferences(Catalog.RoomTypeInfo type, Preferences given, FieldErrors errors) {
        if (given == null || type == null || type.beds() != 2) {
            return null;
        }
        Map<String, String> preferences = new LinkedHashMap<>();
        preferences.put("region", code("REGION", given.region(), "region", errors));
        preferences.put("semester", code("SEMESTER", given.semester(), "semester", errors));
        preferences.put("major", code("MAJOR", given.major(), "major", errors));
        return preferences;
    }

    // ---------------------------------------------------------------- the Not-placed choice

    /**
     * A Not-placed student goes to Round 2 (spec 2026-12-04 D6): the Application is approved again for Round 2 with
     * the form's Room Type, Class and preferences; the paid Deposit carries over and is not topped up. An invited
     * pair is broken for both (invitations are not offered in Round 2).
     */
    @Transactional
    public MovedToRound2 toRound2(String idOrCode, Round2Choice choice) {
        AuthenticatedUser me = currentUser.require(Role.STUDENT);
        ApplicationStore.Application app = applications.find(idOrCode)
                .filter(a -> a.studentId() == me.userId())
                .flatMap(a -> applications.find(a.id(), true))
                .orElseThrow(() -> ApiException.notFound("This Application does not exist."));
        if (!app.status().equals("NOT_PLACED")) {
            throw ApiException.conflict("NOT_NOT_PLACED", "Only a Not-placed Application can move to Round 2.");
        }
        TermSummary term = terms.findPublished(app.termId()).orElseThrow();
        Round2Service.choiceOpen(term, Instant.now(clock));
        Round2Choice c = choice == null ? new Round2Choice(null, null, null) : choice;
        FieldErrors errors = new FieldErrors();
        Catalog.RoomTypeInfo type = roomType(c.roomTypeId(), errors);
        Catalog.RoomClassInfo roomClass = roomClass(term, type, c.roomClassId(), errors);
        Map<String, String> preferences = preferences(type, c.preferences(), errors);
        errors.throwIfAny();
        long termPrice = fees.termPrice(term.id(), type.id(), roomClass.id())
                .orElseThrow(() -> FieldErrors.single("roomClassId", "This Room Type and Room Class are not offered."));
        jdbc.sql("""
                UPDATE app_application SET room_type_id = :type, room_class_id = :class, term_price = :price,
                       surcharge_rate = :surcharge, roommate_preferences = CAST(:preferences AS jsonb),
                       roommate_mode = 'AUTO', partner_application_id = NULL, status = 'APPROVED', round = 2,
                       updated_at = :now, version = version + 1
                WHERE id = :id AND status = 'NOT_PLACED'
                """)
                .param("type", type.id()).param("class", roomClass.id()).param("price", termPrice)
                .param("surcharge", roomClass.surchargeRate())
                .param("preferences", preferences == null ? null : json.writeValueAsString(preferences))
                .param("now", Timestamp.from(Instant.now(clock))).param("id", app.id()).update();
        applications.event(app.id(), "APPROVED", "Moved to Round 2", null, me.userId());
        if (app.partnerApplicationId() != null) {
            applications.find(app.partnerApplicationId(), true)
                    .ifPresent(p -> dropRoommate(p, "Your roommate moved to Round 2"));
        }
        return new MovedToRound2(app.code(), termPrice, noBed.depositPaid(app.id()));
    }

    private record NotPlacedRow(long id, String code, long studentId, String termName, Instant chooseBy,
            int reminders) {
    }

    private List<NotPlacedRow> notPlacedWhere(String condition, Instant now) {
        return jdbc.sql("""
                SELECT a.id, a.code, a.student_id, t.name, t.round2_closes_at, a.not_placed_reminders
                FROM app_application a JOIN cfg_term t ON t.id = a.term_id
                WHERE a.status = 'NOT_PLACED' AND t.round2_closes_at IS NOT NULL AND """ + condition + " " + """
                ORDER BY a.id FOR UPDATE OF a SKIP LOCKED
                """).param("now", Timestamp.from(now))
                .query((rs, i) -> new NotPlacedRow(rs.getLong("id"), rs.getString("code"), rs.getLong("student_id"),
                        rs.getString("name"), rs.getTimestamp("round2_closes_at").toInstant(),
                        rs.getInt("not_placed_reminders")))
                .list();
    }

    /**
     * Round-2 registration closed without the student's choice: the Application is cancelled and the Deposit
     * refunded in full (spec 2026-12-04 D5). Idempotent. @return Applications cancelled
     */
    @Transactional
    public int expireNotPlaced() {
        int expired = 0;
        for (NotPlacedRow row : notPlacedWhere(" t.round2_closes_at <= :now", Instant.now(clock))) {
            long refund = noBed.cancel(row.id(), Set.of("NOT_PLACED"), "No choice made before Round 2 registration closed");
            if (refund >= 0) {
                events.publishEvent(new NotPlacedExpired(row.id(), row.code(), row.studentId(), row.termName(), refund));
                expired++;
            }
        }
        return expired;
    }

    /**
     * Reminds Not-placed students who have not chosen, at {@code round2.reminder_first_days} and
     * {@code round2.reminder_second_days} before Round-2 registration closes, once each. @return reminders sent
     */
    @Transactional
    public int remindNotPlaced() {
        Instant now = Instant.now(clock);
        int firstDays = Math.max(0, parameters.intValue("round2.reminder_first_days"));
        int secondDays = Math.max(0, parameters.intValue("round2.reminder_second_days"));
        int sent = 0;
        for (NotPlacedRow row : notPlacedWhere(" t.round2_closes_at > :now", now)) {
            Duration left = Duration.between(now, row.chooseBy());
            int stage = left.compareTo(Duration.ofDays(secondDays)) <= 0 ? 2
                    : left.compareTo(Duration.ofDays(firstDays)) <= 0 ? 1 : 0;
            if (stage <= row.reminders()) {
                continue;
            }
            jdbc.sql("UPDATE app_application SET not_placed_reminders = :stage WHERE id = :id")
                    .param("stage", stage).param("id", row.id()).update();
            events.publishEvent(new NotPlacedReminder(row.id(), row.code(), row.studentId(), row.termName(),
                    row.chooseBy()));
            sent++;
        }
        return sent;
    }

    private NewApplication insert(TermSummary term, UserDirectory.StudentProfile student, long roomTypeId,
            long roomClassId, long termPrice, BigDecimal surchargeRate, long deposit, String mode,
            Map<String, String> preferences, Map<String, String> contact, Instant depositDueAt, Long partnerId,
            int stayTerms) {
        Instant at = Instant.now(clock);
        Timestamp now = Timestamp.from(at);
        int round = term.roundAt(at);
        return jdbc.sql("""
                WITH next AS (SELECT nextval(pg_get_serial_sequence('app_application', 'id')) AS id)
                INSERT INTO app_application (id, code, term_id, student_id, room_type_id, room_class_id, term_price,
                                             surcharge_rate, deposit_amount, status, roommate_mode, partner_application_id,
                                             roommate_preferences, contact, consent_matching, consent_rules, consented_at,
                                             deposit_due_at, created_at, updated_at, student_name, student_code, gender,
                                             stay_terms, round)
                OVERRIDING SYSTEM VALUE
                SELECT id, 'APP-' || :termCode || '-' || lpad(id::text, greatest(6, length(id::text)), '0'),
                       :term, :student, :type, :class, :price, :surcharge, :deposit, 'AWAITING_DEPOSIT', :mode, :partner,
                       CAST(:preferences AS jsonb), CAST(:contact AS jsonb), TRUE, TRUE, :now, :due, :now, :now,
                       :studentName, :studentCode, :gender, :stayTerms, :round
                FROM next
                RETURNING id, code
                """)
                .param("termCode", term.code())
                .param("term", term.id())
                .param("student", student.userId())
                .param("studentName", student.name())
                .param("studentCode", student.studentCode())
                .param("gender", student.gender())
                .param("type", roomTypeId)
                .param("class", roomClassId)
                .param("price", termPrice)
                .param("surcharge", surchargeRate)
                .param("deposit", deposit)
                .param("mode", mode)
                .param("partner", partnerId)
                .param("preferences", preferences == null ? null : json.writeValueAsString(preferences))
                .param("contact", json.writeValueAsString(contact))
                .param("now", now)
                .param("due", Timestamp.from(depositDueAt))
                .param("stayTerms", stayTerms)
                .param("round", round)
                .query((rs, i) -> new NewApplication(rs.getLong("id"), rs.getString("code")))
                .single();
    }

    // ---------------------------------------------------------------- invitation answer

    /** @param stayTerms the invitee's stay length when accepting; null = 1 */
    @Transactional
    public Responded respond(long invitationId, boolean accept, Integer stayTerms) {
        AuthenticatedUser me = currentUser.require(Role.STUDENT);
        record Invitation(long id, long termId, long inviterApplicationId, Instant expiresAt) {
        }
        Invitation invitation = jdbc.sql("""
                SELECT id, term_id, inviter_application_id, expires_at FROM app_roommate_invitation
                WHERE id = :id AND invitee_student_id = :me AND status = 'PENDING' FOR UPDATE
                """)
                .param("id", invitationId).param("me", me.userId())
                .query((rs, i) -> new Invitation(rs.getLong("id"), rs.getLong("term_id"),
                        rs.getLong("inviter_application_id"), rs.getTimestamp("expires_at").toInstant()))
                .optional()
                .orElseThrow(() -> ApiException.notFound("This invitation does not exist or was already answered."));
        Instant now = Instant.now(clock);
        ApplicationStore.Application inviter = applications.find(invitation.inviterApplicationId(), true).orElseThrow();
        if (!invitation.expiresAt().isAfter(now) || !inviter.live()) {
            // The expiry job closes it and frees the inviter.
            throw ApiException.conflict("INVITATION_CLOSED", "This invitation is no longer open.");
        }
        if (!accept) {
            closeInvitation(invitation.id(), "DECLINED");
            dropRoommate(inviter, "Roommate invitation not accepted");
            return new Responded(null, null);
        }

        TermSummary term = openTerm(invitation.termId());
        EligibilityService.Result check = eligibility.check(me.userId(), term);
        if (!check.eligible()) {
            throw ApiException.conflict("NOT_ELIGIBLE", "You cannot apply for " + term.name() + ". " + check.reasons());
        }
        UserDirectory.StudentProfile profile = users.studentProfile(me.userId()).orElseThrow();
        FieldErrors errors = new FieldErrors();
        int terms = stayTerms(stayTerms, me.userId(), errors);
        errors.throwIfAny();
        Map<String, String> contact = profileContact(profile);
        Instant depositDueAt = byClose(term, now, Duration.ofHours(term.depositWindowHours()));
        // Accepting the invitation on its screen is the consent to matching and the rules (it states both).
        NewApplication created = insert(term, profile, inviter.roomTypeId(), inviter.roomClassId(),
                inviter.termPrice(), inviter.surchargeRate(), inviter.depositAmount(), "INVITE", null, contact,
                depositDueAt, inviter.id(), terms);
        Billing.IssuedInvoice invoice = billing.issueDeposit(new Billing.DepositRequest(term.id(), me.userId(),
                created.id(), created.code(), inviter.termPrice(), inviter.depositAmount(), depositDueAt));
        jdbc.sql("UPDATE app_application SET partner_application_id = :partner, updated_at = :now WHERE id = :id")
                .param("partner", created.id()).param("now", Timestamp.from(now)).param("id", inviter.id()).update();
        jdbc.sql("""
                UPDATE app_roommate_invitation SET status = 'ACCEPTED', invitee_application_id = :app,
                       responded_at = :now, version = version + 1
                WHERE id = :id
                """)
                .param("app", created.id()).param("now", Timestamp.from(now)).param("id", invitation.id()).update();
        applications.event(created.id(), "AWAITING_DEPOSIT", "Roommate invitation accepted", null, me.userId());
        applications.event(inviter.id(), inviter.status(), "Roommate accepted the invitation", null, me.userId());
        events.publishEvent(new ApplicationCreated(created.id(), created.code(), me.userId(), term.name(),
                inviter.depositAmount(), depositDueAt, invoice.code()));
        return new Responded(created.code(), invoice.code());
    }

    // ---------------------------------------------------------------- Deposit paid

    /** Runs in Billing's transaction: the Application and the Payment commit together. */
    @EventListener
    void on(PaymentConfirmed payment) {
        if (!payment.type().equals("DEPOSIT") || payment.applicationId() == null) {
            return;
        }
        ApplicationStore.Application app = applications.find(payment.applicationId(), true).orElse(null);
        if (app != null && Set.of("REJECTED", "CANCELLED", "EXPIRED").contains(app.status())) {
            // The claim was confirmed after the Application ended: the money goes back in full (BE-APP-BIL-04).
            billing.requestRefund(payment.invoiceId(), "APPLICATION_CANCEL", app.id(),
                    "Deposit confirmed after Application " + app.code() + " ended", "APPLICATION_REJECTED");
            return;
        }
        if (app == null || !app.status().equals("AWAITING_DEPOSIT")) {
            return;
        }
        jdbc.sql("UPDATE app_application SET submitted_at = :paidAt, updated_at = :paidAt WHERE id = :id")
                .param("paidAt", Timestamp.from(payment.paidAt())).param("id", app.id()).update();
        applications.event(app.id(), "AWAITING_DEPOSIT", "Deposit paid", null, null);
        if (app.roommateMode().equals("INVITE") && waitingForPartner(app)) {
            applications.transition(app.id(), Set.of("AWAITING_DEPOSIT"), "AWAITING_ROOMMATE");
            applications.event(app.id(), "AWAITING_ROOMMATE", "Waiting for your roommate", null, null);
            return;
        }
        submit(app, Set.of("AWAITING_DEPOSIT"));
        if (app.partnerApplicationId() != null) {
            applications.find(app.partnerApplicationId(), true)
                    .filter(p -> p.status().equals("AWAITING_ROOMMATE"))
                    .ifPresent(p -> submit(p, Set.of("AWAITING_ROOMMATE")));
        }
    }

    /** The partner has not paid yet, or the invitation is still unanswered. */
    private boolean waitingForPartner(ApplicationStore.Application app) {
        if (app.partnerApplicationId() != null) {
            return applications.find(app.partnerApplicationId(), true)
                    .map(p -> p.status().equals("AWAITING_DEPOSIT")).orElse(false);
        }
        return jdbc.sql("""
                SELECT count(*) FROM app_roommate_invitation WHERE inviter_application_id = :app AND status = 'PENDING'
                """).param("app", app.id()).query(Long.class).single() > 0;
    }

    private void submit(ApplicationStore.Application app, Set<String> from) {
        if (applications.transition(app.id(), from, "SUBMITTED")) {
            applications.event(app.id(), "SUBMITTED", "Submitted to the dormitory office", null, null);
            TermSummary term = terms.findPublished(app.termId()).orElseThrow();
            events.publishEvent(new ApplicationSubmitted(app.id(), app.code(), app.studentId(), term.name(),
                    term.resultsPublishedAt()));
        }
    }

    // ---------------------------------------------------------------- payment claims and forfeits

    /**
     * A Manager rejected the Deposit claim (Billing's transaction): the Deposit window continues to the Invoice's new
     * deadline; after too many rejections the Invoice is void and the Application expires (spec §6.7).
     */
    @EventListener
    void on(PaymentClaimRejected e) {
        if (!e.type().equals("DEPOSIT") || e.applicationId() == null) {
            return;
        }
        ApplicationStore.Application app = applications.find(e.applicationId(), true).orElse(null);
        if (app == null || !app.status().equals("AWAITING_DEPOSIT")) {
            return;
        }
        if (!e.cancelled()) {
            jdbc.sql("UPDATE app_application SET deposit_due_at = :due, updated_at = :now WHERE id = :id")
                    .param("due", Timestamp.from(e.dueAt())).param("now", Timestamp.from(Instant.now(clock)))
                    .param("id", app.id()).update();
            applications.event(app.id(), "AWAITING_DEPOSIT", "Deposit transfer not confirmed", e.reason(), null);
            return;
        }
        if (applications.transition(app.id(), Set.of("AWAITING_DEPOSIT"), "EXPIRED")) {
            applications.event(app.id(), "EXPIRED", "Expired: the Deposit transfer was rejected " + e.rejected()
                    + " times", e.reason(), null);
            cancelPendingInvitation(app.id());
            if (app.partnerApplicationId() != null) {
                applications.find(app.partnerApplicationId(), true)
                        .ifPresent(p -> dropRoommate(p, "Your roommate's Deposit was not confirmed"));
            }
        }
    }

    /** The Balance was not paid in time (Assignment's transaction): the Application is Forfeited. */
    @EventListener
    void on(AllocationForfeited e) {
        if (e.applicationId() != null && applications.transition(e.applicationId(), Set.of("ALLOCATED"), "FORFEITED")) {
            applications.event(e.applicationId(), "FORFEITED", e.reason().equals("UNPAID")
                    ? "Bed released: the Balance was not paid by its deadline"
                    : "Bed released: the Balance transfer was not confirmed", "The Deposit is kept.", null);
        }
    }

    // ---------------------------------------------------------------- cancel

    @Transactional
    public void cancel(String idOrCode, String reason) {
        AuthenticatedUser me = currentUser.require(Role.STUDENT);
        ApplicationStore.Application app = applications.find(idOrCode)
                .filter(a -> a.studentId() == me.userId())
                .flatMap(a -> applications.find(a.id(), true))
                .orElseThrow(() -> ApiException.notFound("This Application does not exist."));
        TermSummary term = terms.findPublished(app.termId()).orElseThrow();
        if (!canCancel(app, term)) {
            throw ApiException.conflict("CANNOT_CANCEL", "This Application can no longer be cancelled here. "
                    + "Contact the dormitory office.");
        }
        if (billing.invoicesOfApplication(app.id()).stream().anyMatch(i -> i.status().equals("Awaiting confirmation"))) {
            throw ApiException.conflict("CLAIM_WAITING",
                    "A Manager is checking your transfer. Cancel once it is confirmed or rejected.");
        }
        String note = reason == null || reason.isBlank() ? null : reason.trim();
        jdbc.sql("""
                UPDATE app_application SET status = 'CANCELLED', cancelled_at = :now, cancel_reason = :reason,
                       updated_at = :now, version = version + 1
                WHERE id = :id
                """)
                .param("now", Timestamp.from(Instant.now(clock))).param("reason", note).param("id", app.id()).update();
        applications.event(app.id(), "CANCELLED", "Cancelled by you", note, me.userId());
        for (Billing.InvoiceLine invoice : billing.invoicesOfApplication(app.id())) {
            if (!billing.voidUnpaid(invoice.id(), "Application cancelled") && billing.isPaid(invoice.id())) {
                billing.requestRefund(invoice.id(), "APPLICATION_CANCEL", app.id(),
                        "Application " + app.code() + " cancelled by the student", CANCEL_RULE);
            }
        }
        cancelPendingInvitation(app.id());
        if (app.partnerApplicationId() != null) {
            applications.find(app.partnerApplicationId(), true)
                    .ifPresent(p -> dropRoommate(p, "Your roommate cancelled their Application"));
        }
    }

    /**
     * Refund rule of a student who cancels: 0 % by default, so applying and cancelling is not a way to move money
     * around (user decision 05/12/2026). A student left without a Bed by the dormitory is refunded by other rules.
     */
    static final String CANCEL_RULE = "CANCEL_BY_STUDENT";

    /** While registration of the Application's round is open, and not once a Bed is allocated. */
    boolean canCancel(ApplicationStore.Application app, TermSummary term) {
        return CANCELLABLE.contains(app.status()) && Instant.now(clock).isBefore(cancelDeadline(term, app.round()));
    }

    Instant cancelDeadline(TermSummary term, int round) {
        return term.closesAt(round);
    }

    // ---------------------------------------------------------------- expiry (scheduled)

    /** Applications whose Deposit window passed, and invitations nobody answered. Idempotent. */
    @Transactional
    public int expireOverdue() {
        Instant now = Instant.now(clock);
        List<Long> overdue = jdbc.sql("""
                SELECT id FROM app_application WHERE status = 'AWAITING_DEPOSIT' AND deposit_due_at < :now
                ORDER BY id FOR UPDATE SKIP LOCKED
                """).param("now", Timestamp.from(now)).query(Long.class).list();
        int expired = 0;
        for (long id : overdue) {
            ApplicationStore.Application app = applications.find(id, true).orElseThrow();
            List<Billing.InvoiceLine> invoices = billing.invoicesOfApplication(id);
            if (invoices.stream().anyMatch(i -> billing.isPaid(i.id()) || i.status().equals("Awaiting confirmation"))) {
                continue; // paid, or a claim stops the clock until a Manager decides (spec §6.7)
            }
            if (applications.transition(id, Set.of("AWAITING_DEPOSIT"), "EXPIRED")) {
                expired++;
                applications.event(id, "EXPIRED", "Expired: the Deposit was not paid in time", null, null);
                invoices.forEach(i -> billing.voidUnpaid(i.id(), "Deposit window passed"));
                cancelPendingInvitation(id);
                if (app.partnerApplicationId() != null) {
                    applications.find(app.partnerApplicationId(), true)
                            .ifPresent(p -> dropRoommate(p, "Your roommate did not pay the Deposit in time"));
                }
            }
        }
        List<long[]> invitations = jdbc.sql("""
                SELECT id, inviter_application_id FROM app_roommate_invitation
                WHERE status = 'PENDING' AND expires_at < :now ORDER BY id FOR UPDATE SKIP LOCKED
                """).param("now", Timestamp.from(now))
                .query((rs, i) -> new long[] { rs.getLong("id"), rs.getLong("inviter_application_id") }).list();
        for (long[] inv : invitations) {
            closeInvitation(inv[0], "EXPIRED");
            applications.find(inv[1], true).ifPresent(a -> dropRoommate(a, "Roommate invitation expired"));
        }
        return expired;
    }

    // ---------------------------------------------------------------- helpers

    /** Stay length: 1 when not given; else 1 to the student's maximum. */
    private int stayTerms(Integer value, long studentId, FieldErrors errors) {
        if (value == null) {
            return 1;
        }
        int max = users.studentProfile(studentId).map(eligibility::maxStayTerms).orElse(1);
        errors.check(value >= 1 && value <= max, "stayTerms", "Choose from 1 to " + max + " Terms.");
        return Math.max(1, Math.min(value, max));
    }

    /** The pair is off: the remaining Application is matched automatically and, if paid, submitted. */
    void dropRoommate(ApplicationStore.Application app, String text) {
        if (!app.live() || !app.roommateMode().equals("INVITE")) {
            return;
        }
        jdbc.sql("""
                UPDATE app_application SET roommate_mode = 'AUTO', partner_application_id = NULL, updated_at = :now,
                       version = version + 1
                WHERE id = :id
                """).param("now", Timestamp.from(Instant.now(clock))).param("id", app.id()).update();
        applications.event(app.id(), app.status(), text, "You will be matched automatically.", null);
        if (app.status().equals("AWAITING_ROOMMATE")) {
            submit(app, Set.of("AWAITING_ROOMMATE"));
        }
    }

    void cancelPendingInvitation(long inviterApplicationId) {
        jdbc.sql("""
                UPDATE app_roommate_invitation SET status = 'CANCELLED', responded_at = :now, version = version + 1
                WHERE inviter_application_id = :app AND status = 'PENDING'
                """).param("now", Timestamp.from(Instant.now(clock))).param("app", inviterApplicationId).update();
    }

    private void closeInvitation(long id, String status) {
        jdbc.sql("""
                UPDATE app_roommate_invitation SET status = :status, responded_at = :now, version = version + 1
                WHERE id = :id AND status = 'PENDING'
                """).param("status", status).param("now", Timestamp.from(Instant.now(clock))).param("id", id).update();
    }

    /** The Term must be open for registration (the system sets the Term; the student cannot pick another). */
    /**
     * {@code now + window}, but never after the registration close of the round open now: at close nothing of the
     * round is left to pay or answer (user decision 05/12/2026).
     */
    private static Instant byClose(TermSummary term, Instant now, Duration window) {
        Instant end = now.plus(window);
        Instant close = term.closesAt(term.roundAt(now));
        return close != null && close.isBefore(end) ? close : end;
    }

    private TermSummary openTerm(Long termId) {
        TermSummary term = eligibility.registrationTerm(termId)
                .orElseThrow(() -> ApiException.conflict("REGISTRATION_CLOSED", "No Term is open for registration now."));
        if (!term.registrationOpen()) {
            throw ApiException.conflict("REGISTRATION_CLOSED", "Registration for " + term.name() + " is not open.");
        }
        return term;
    }

    private String code(String list, String value, String field, FieldErrors errors) {
        Optional<Lookups.Lookup> found = lookups.find(list, value);
        errors.check(found.isPresent(), "roommate", "Choose a " + field + " from the list.");
        return found.map(Lookups.Lookup::code).orElse(null);
    }

    /**
     * Snapshot of the contact the request gives, or null when it gives none (the wizard no longer asks: R-16). Every
     * field is optional; a filled one must be valid.
     */
    private Map<String, String> contact(Contact c, FieldErrors errors) {
        if (c == null || Stream.of(c.phone(), c.email(), c.emergencyName(), c.relationship(), c.emergencyPhone())
                .noneMatch(ApplicationService::hasText)) {
            return null;
        }
        errors.check(!hasText(c.phone()) || phone(c.phone()), "phone", "Enter a phone number of 8 to 15 digits.");
        errors.check(!hasText(c.emergencyName()) || c.emergencyName().trim().length() <= 150, "emergencyName",
                "Use at most 150 characters.");
        Optional<Lookups.Lookup> relationship = hasText(c.relationship())
                ? lookups.find("RELATIONSHIP", c.relationship()) : Optional.empty();
        errors.check(!hasText(c.relationship()) || relationship.isPresent(), "relationship", "Choose the relationship.");
        errors.check(!hasText(c.emergencyPhone()) || phone(c.emergencyPhone()), "emergencyPhone",
                "Enter a phone number of 8 to 15 digits.");
        errors.check(!hasText(c.email()) || c.email().trim().matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")
                && c.email().trim().length() <= 254, "email", "Enter a valid email.");
        Map<String, String> snapshot = new LinkedHashMap<>();
        snapshot.put("phone", hasText(c.phone()) ? c.phone().trim() : null);
        snapshot.put("email", hasText(c.email()) ? c.email().trim() : null);
        snapshot.put("emergencyName", hasText(c.emergencyName()) ? c.emergencyName().trim() : null);
        snapshot.put("relationship", relationship.map(Lookups.Lookup::label).orElse(null));
        snapshot.put("emergencyPhone", hasText(c.emergencyPhone()) ? c.emergencyPhone().trim() : null);
        return snapshot;
    }

    /** Snapshot from the student's profile: what the dormitory office has on file, possibly nothing. */
    private Map<String, String> profileContact(UserDirectory.StudentProfile profile) {
        Map<String, String> contact = new LinkedHashMap<>();
        contact.put("phone", profile.phone());
        contact.put("email", null);
        contact.put("emergencyName", profile.emergencyName());
        contact.put("relationship", lookups.find("RELATIONSHIP", profile.emergencyRelationship())
                .map(Lookups.Lookup::label).orElse(profile.emergencyRelationship()));
        contact.put("emergencyPhone", profile.emergencyPhone());
        return contact;
    }

    private static String or(String value, String fallback) {
        return hasText(value) ? value : fallback;
    }

    private static boolean phone(String value) {
        if (!hasText(value) || !value.trim().matches("\\+?[0-9 .()-]{8,20}")) {
            return false;
        }
        long digits = value.chars().filter(Character::isDigit).count();
        return digits >= 8 && digits <= 15;
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }
}
