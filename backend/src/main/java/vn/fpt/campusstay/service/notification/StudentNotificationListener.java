package vn.fpt.campusstay.service.notification;

import java.text.NumberFormat;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Component;

import vn.fpt.campusstay.event.ApplicationCreated;
import vn.fpt.campusstay.event.ApplicationRejected;
import vn.fpt.campusstay.event.ApplicationWaitlisted;
import vn.fpt.campusstay.event.WaitlistEnded;
import vn.fpt.campusstay.event.ApplicationNotPlaced;
import vn.fpt.campusstay.event.NoBedLeft;
import vn.fpt.campusstay.event.NotPlacedExpired;
import vn.fpt.campusstay.event.NotPlacedReminder;
import vn.fpt.campusstay.event.Round2Offered;
import vn.fpt.campusstay.event.ApplicationSubmitted;
import vn.fpt.campusstay.event.RoommateInvited;
import vn.fpt.campusstay.event.AllocationCreated;
import vn.fpt.campusstay.event.InvoiceIssued;
import vn.fpt.campusstay.event.PaymentConfirmed;
import vn.fpt.campusstay.event.InspectionScheduled;
import vn.fpt.campusstay.event.MaintenanceUpdated;
import vn.fpt.campusstay.event.MaintenanceVisitPlanned;
import vn.fpt.campusstay.event.RoomChangeDecided;
import vn.fpt.campusstay.event.SwapDecided;
import vn.fpt.campusstay.event.SwapInvited;
import vn.fpt.campusstay.config.TimeConfig;

/** Turns Applications, Assignment, Billing, Maintenance and Requests events into the student's in-app notifications, after the change committed ({@link AfterCommit}). */
@Component
class StudentNotificationListener {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(TimeConfig.CAMPUS_ZONE);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy")
            .withZone(TimeConfig.CAMPUS_ZONE);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final InAppNotifier notifier;

    StudentNotificationListener(InAppNotifier notifier) {
        this.notifier = notifier;
    }

    @AfterCommit
    void on(ApplicationWaitlisted e) {
        notifier.notify(e.studentId(), "WAITLISTED",
                Map.of("term", e.termName(), "until", e.until() == null ? "check-in" : e.until().format(DATE)),
                "/student/applications/" + e.applicationCode());
    }

    @AfterCommit
    void on(ApplicationNotPlaced e) {
        notifier.notify(e.studentId(), "NOT_PLACED", Map.of("term", e.termName(), "reason", e.reason(),
                "until", WHEN.format(e.chooseBy())), "/student/applications/" + e.applicationCode());
    }

    @AfterCommit
    void on(NotPlacedReminder e) {
        notifier.notify(e.studentId(), "NOT_PLACED_REMINDER", Map.of("term", e.termName(),
                "until", WHEN.format(e.chooseBy())), "/student/applications/" + e.applicationCode());
    }

    @AfterCommit
    void on(NotPlacedExpired e) {
        notifier.notify(e.studentId(), "NOT_PLACED_EXPIRED", Map.of("term", e.termName(), "amount", vnd(e.refund())),
                "/student/applications/" + e.applicationCode());
    }

    @AfterCommit
    void on(NoBedLeft e) {
        notifier.notify(e.studentId(), "NO_BED_LEFT", Map.of("term", e.termName(), "amount", vnd(e.refund())),
                "/student/applications/" + e.applicationCode());
    }

    @AfterCommit
    void on(WaitlistEnded e) {
        notifier.notify(e.studentId(), "WAITLIST_ENDED", Map.of("term", e.termName(), "amount", vnd(e.refund())),
                "/student/applications/" + e.applicationCode());
    }

    @AfterCommit
    void on(ApplicationCreated e) {
        notifier.notify(e.studentId(), "DEPOSIT_DUE",
                Map.of("amount", vnd(e.depositAmount()), "dueAt", WHEN.format(e.depositDueAt()), "term", e.termName()),
                "/student/invoices/" + e.depositInvoiceCode() + "/pay");
    }

    @AfterCommit
    void on(RoommateInvited e) {
        notifier.notify(e.inviteeStudentId(), "ROOMMATE_INVITATION",
                Map.of("fromName", e.fromName(), "roomType", e.roomTypeName(), "term", e.termName(),
                        "expiresAt", WHEN.format(e.expiresAt())),
                "/student/roommate-invitation");
    }

    @AfterCommit
    void on(ApplicationSubmitted e) {
        notifier.notify(e.studentId(), "APPLICATION_SUBMITTED",
                Map.of("term", e.termName(), "resultsAt", day(e.resultsPublishedAt())),
                "/student/applications/" + e.applicationCode());
    }

    @AfterCommit
    void on(PaymentConfirmed e) {
        notifier.notify(e.studentId(), "PAYMENT_CONFIRMED", Map.of("amount", vnd(e.amount()), "title", e.title()),
                "/student/invoices");
    }

    @AfterCommit
    void on(ApplicationRejected e) {
        notifier.notify(e.studentId(), "APPLICATION_REJECTED", Map.of("term", e.termName(), "note", e.note()),
                "/student/applications/" + e.applicationCode());
    }

    @AfterCommit
    void on(AllocationCreated e) {
        notifier.notify(e.studentId(), "ALLOCATION_PUBLISHED",
                Map.of("room", e.room(), "bed", e.bed(), "term", e.termName(), "dueAt",
                        e.balanceDueAt() == null ? "the date shown in Invoices" : WHEN.format(e.balanceDueAt())),
                "/student/room");
    }

    @AfterCommit
    void on(MaintenanceUpdated e) {
        notifier.notify(e.reporterId(), "MAINTENANCE_UPDATED", Map.of("title", e.title(), "status", e.status()),
                maintenanceLink(e.code()));
    }

    @AfterCommit
    void on(MaintenanceVisitPlanned e) {
        notifier.notify(e.studentId(), "MAINTENANCE_VISIT_PLANNED",
                Map.of("title", e.title(), "room", e.room(), "window", e.window()), maintenanceLink(e.code()));
    }

    /** My requests with the request open (web drawer, mobile detail screen). */
    private static String maintenanceLink(String code) {
        return code == null ? "/student/requests" : "/student/requests?request=" + code;
    }

    @AfterCommit
    void on(InvoiceIssued e) {
        notifier.notify(e.studentId(), "INVOICE_ISSUED",
                Map.of("title", e.title(), "amount", vnd(e.amount()), "dueAt", WHEN.format(e.dueAt())),
                "/student/invoices/" + e.code() + "/pay");
    }

    @AfterCommit
    void on(RoomChangeDecided e) {
        notifier.notify(e.studentId(), "ROOM_CHANGE_DECIDED", Map.of("decision", e.decision()), "/student/requests");
    }

    @AfterCommit
    void on(SwapInvited e) {
        notifier.notify(e.inviteeId(), "SWAP_INVITATION",
                Map.of("fromName", e.fromName(), "expiresAt", WHEN.format(e.expiresAt())),
                "/student/requests/swap/invitations/" + e.code());
    }

    @AfterCommit
    void on(SwapDecided e) {
        notifier.notify(e.studentId(), "SWAP_DECIDED", Map.of("decision", e.decision()), "/student/requests");
    }

    @AfterCommit
    void on(Round2Offered e) {
        notifier.notify(e.studentId(), "ROUND2_OFFER", Map.of("expiresAt", WHEN.format(e.expiresAt())),
                "/student/round-2-offer");
    }

    @AfterCommit
    void on(InspectionScheduled e) {
        // dueAt is the start of the day after the last day.
        Map<String, String> values = Map.of("from", DAY.format(e.from()),
                "until", DAY.format(e.dueAt().minusSeconds(1)));
        e.studentIds().forEach(student -> notifier.notify(student, "INSPECTION_SCHEDULED", values, "/student/room"));
    }

    private static String vnd(long amount) {
        return NumberFormat.getIntegerInstance(Locale.US).format(amount) + " VND";
    }

    private static String day(Instant instant) {
        return instant == null ? "" : DAY.format(instant);
    }
}
