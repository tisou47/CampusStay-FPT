package vn.fpt.campusstay.event;

import java.time.Instant;

/** A Manager reminded a continuing resident to pay their overdue Invoices by the pay-by date (spec 2026-12-06 R10). */
public record DebtReminderSent(long studentId, String termName, Instant payBy) {
}
