package vn.fpt.campusstay.event;

/**
 * Round-2 registration closed without the Not-placed student's choice: the Application is cancelled and the
 * Deposit refunded in full (spec 2026-12-04 D5).
 *
 * @param refund the Deposit paid (VND)
 */
public record NotPlacedExpired(long applicationId, String applicationCode, long studentId, String termName,
        long refund) {
}
