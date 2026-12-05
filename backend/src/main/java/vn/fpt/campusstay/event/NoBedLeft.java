package vn.fpt.campusstay.event;

/**
 * Round 2 found no Bed for the student: the Application is cancelled and {@code refund} (the Deposit paid, VND) waits
 * for a Manager (Notifications: "Your Application is cancelled").
 */
public record NoBedLeft(long applicationId, String applicationCode, long studentId, String termName, long refund) {
}
