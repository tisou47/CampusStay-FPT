package vn.fpt.campusstay.service.setting;

/** Settings public API: utility prices and rounding (Admin › Utility), for Billing's check-out settlement and bills. */
public interface UtilityPolicy {

    /**
     * @param rounding       e.g. {@code ROUND_UP_1000}: shares are rounded up to whole thousands
     * @param paymentDueDays days a utility charge may stay unpaid
     * @param freeKwh        free electricity per person per month (kWh); a resident pays only above it
     * @param freeM3         free water per person per month (m³)
     */
    record Prices(long priceKwh, long priceM3, String rounding, int paymentDueDays, long freeKwh, long freeM3) {

        /** Applies the rounding rule to an amount in VND. */
        public long round(long amount) {
            if (rounding != null && rounding.startsWith("ROUND_UP_")) {
                long step = Long.parseLong(rounding.substring("ROUND_UP_".length()));
                return step <= 0 ? amount : Math.ceilDiv(amount, step) * step;
            }
            return amount;
        }
    }

    Prices prices();

    /** Students with an overdue Invoice may not ask for a room change or swap (Admin › Utility). */
    boolean blockChangesWhenOverdue();
}
