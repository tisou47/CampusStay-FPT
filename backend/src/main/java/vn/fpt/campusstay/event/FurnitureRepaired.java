package vn.fpt.campusstay.event;

import java.time.Instant;

/**
 * A Maintenance Request on a furniture item is done (Maintenance → Assignment): closed, or resolved while nobody lives
 * in the Room. The check-in inventories whose record (report 1) found the item Worn, Damaged or Missing record the
 * repair, in the same transaction.
 *
 * @param reportedAt when the request was filed: only inventories opened after it took their record from it
 * @param doneAt     when the repair was done
 */
public record FurnitureRepaired(long requestId, String requestCode, long roomId, long itemId, Instant reportedAt,
        Instant doneAt) {
}
