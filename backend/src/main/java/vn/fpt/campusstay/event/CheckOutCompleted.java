package vn.fpt.campusstay.event;

/**
 * Staff completed a resident's check-out and settled the deposit, utilities, and damages.
 * {@code refund} is positive when a refund is queued for the Block Manager's approval, negative when the balance was
 * invoiced to the student; {@code held}, {@code utility}, {@code unpaid} and {@code damage} are the settlement's parts.
 */
public record CheckOutCompleted(long studentId, String room, long refund, boolean refundPending, long held,
        long utility, long unpaid, long damage) {
}
