package vn.fpt.campusstay.service.billing;

import java.time.LocalDate;
import java.util.Optional;

/**
 * When a check-out refund may be paid (spec 2026-12-06 R4): damage found until then is taken from it. Implemented by
 * ASG, which knows the stay and the next Term's check-in.
 */
public interface RefundHolds {

    /** The first day the refund of this Allocation's check-out may be paid; empty when it is not held. */
    Optional<LocalDate> releaseDay(long allocationId);
}
