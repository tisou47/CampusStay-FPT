package vn.fpt.campusstay.service.notification;

import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import vn.fpt.campusstay.common.i18n.Messages;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.event.NextTermAllocationCancelled;
import vn.fpt.campusstay.event.NextTermRequestDecided;
import vn.fpt.campusstay.event.RenewalWorkUndecided;
import vn.fpt.campusstay.event.RoundResultsDue;
import vn.fpt.campusstay.event.RequestsWindowOpened;
import vn.fpt.campusstay.service.auth.UserDirectory;

/**
 * The Term transition (spec §10): the requests window (where a continuing resident stays), consents asked,
 * next-Term requests decided, a next-Term Bed released and the Managers' alert before the decision deadline. In-app
 * (and push); a released Bed also goes by email, in the student's language. Same transaction as the change.
 */
@Component
class RenewalNotificationListener {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(TimeConfig.CAMPUS_ZONE);
    /** Why a next-Term Bed was released, as the notification says it (translated with the catalog). */
    private static final Map<String, String> WHY = Map.of(
            "FEE_NOT_PAID", "the next-Term fee was not paid by its deadline",
            "NOT_ENROLLED", "you are not enrolled for the Term",
            "TERMINATED", "your stay was terminated",
            "DEBT", "an overdue Invoice was not paid by the pay-by date");

    private final InAppNotifier notifier;
    private final EmailOutbox outbox;
    private final UserDirectory users;
    private final Messages messages;

    RenewalNotificationListener(InAppNotifier notifier, EmailOutbox outbox, UserDirectory users, Messages messages) {
        this.notifier = notifier;
        this.outbox = outbox;
        this.users = users;
        this.messages = messages;
    }

    @AfterCommit
    void on(RequestsWindowOpened e) {
        for (RequestsWindowOpened.Continuing s : e.students()) {
            notifier.notify(s.studentId(), "REQUESTS_WINDOW_OPEN", Map.of("room", s.room(), "term", e.termName(),
                    "closesAt", WHEN.format(e.closesAt())), "/student/room");
        }
    }

    /** The student is told why the next-Term Bed was released (also by email); an end at the desk says nothing. */
    @AfterCommit
    void on(NextTermAllocationCancelled e) {
        String why = WHY.get(e.reason());
        if (why == null) {
            return;
        }
        Map<String, String> values = new HashMap<>(Map.of("term", e.termName(), "room", e.room(), "why", why,
                "checkOutBy", e.checkOutBy() == null ? "-" : DAY.format(e.checkOutBy())));
        notifier.notify(e.studentId(), "NEXT_TERM_CANCELLED", values, "/student/room");
        email(e.studentId(), "NEXT_TERM_CANCELLED", values, "why");
    }

    /** A Manager's reminder to pay overdue Invoices before the next-Term fees (spec 2026-12-06 R10). */
    @AfterCommit
    void on(vn.fpt.campusstay.event.DebtReminderSent e) {
        Map<String, String> values = Map.of("term", e.termName(), "payBy", DAY.format(
                e.payBy().atZone(TimeConfig.CAMPUS_ZONE)));
        notifier.notify(e.studentId(), "DEBT_REMINDER", values, "/student/invoices");
        email(e.studentId(), "DEBT_REMINDER", values, null);
    }

    @AfterCommit
    void on(NextTermRequestDecided e) {
        for (long student : e.studentIds()) {
            notifier.notify(student, "NEXT_TERM_REQUEST_DECIDED", Map.of("kind", e.kind(), "decision", e.decision(),
                    "note", e.note() == null ? "" : e.note()), "/student/requests");
        }
    }

    @AfterCommit
    void on(RenewalWorkUndecided e) {
        Map<String, String> values = Map.of("term", e.termName(), "requests", String.valueOf(e.requests()),
                "items", String.valueOf(e.reconciliationItems()), "dueAt", WHEN.format(e.dueAt()));
        users.activeUserIds("MANAGER").forEach(m -> notifier.notify(m, "RENEWAL_UNDECIDED", values,
                "/manager/next-term/requests"));
    }

    /** A round of the assignment is not published close to its deadline (two-round assignment, spec 2026-12-04 §8). */
    @AfterCommit
    void on(RoundResultsDue e) {
        Map<String, String> values = Map.of("term", e.termName(), "round", String.valueOf(e.round()),
                "dueAt", WHEN.format(e.deadline()));
        users.activeUserIds("MANAGER").forEach(m -> notifier.notify(m, "ROUND_RESULTS_DUE", values,
                "/manager/assignment?tab=results"));
    }

    /** @param translated a value that is a system sentence: in Vietnamese for a Vietnamese reader */
    private void email(long studentId, String template, Map<String, String> values, String translated) {
        users.studentProfile(studentId).filter(p -> p.email() != null).ifPresent(p -> {
            String locale = users.locale(studentId);
            Map<String, String> all = new HashMap<>(values);
            all.put("name", p.name());
            if (translated != null && all.get(translated) != null) {
                all.put(translated, messages.translate(all.get(translated), locale));
            }
            outbox.enqueue(template, p.email(), locale, all);
        });
    }
}
