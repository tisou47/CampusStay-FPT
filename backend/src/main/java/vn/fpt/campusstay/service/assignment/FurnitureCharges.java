package vn.fpt.campusstay.service.assignment;

/**
 * Assignment's answer to "who pays for this repair" (spec 2026-12-06, Maintenance charges): a repair of an item the
 * students damaged is charged to who lived with it since its last record; damage already in that record is free.
 */
public interface FurnitureCharges {

    /**
     * Charges the repair of {@code itemId} of {@code roomId} as damage from its last record.
     *
     * @return the whole amount charged (0: already damaged in the record, no record, or nobody lived there)
     */
    long chargeRepair(long itemId, long roomId, String requestCode, long requestId, java.time.Instant reportedAt);
}
