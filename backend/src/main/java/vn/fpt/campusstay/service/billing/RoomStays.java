package vn.fpt.campusstay.service.billing;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/**
 * Port implemented by Assignment, which owns Allocations: who lived in which Room and
 * when, to split a shared meter between residents. Billing must not read Assignment
 * tables and Assignment already depends on Billing.
 */
public interface RoomStays {

    /**
     * A resident's stay in a Room.
     *
     * @param from       when the student started living in the Room (door code released or desk check-in, or the
     *                   move into it)
     * @param to         when the stay ended, null while it lasts
     * @param checkedOut the stay ended with a check-out, whose utility share was settled from the Utility Deposit
     * @param noCheckOut the stay ended without a check-out (spec 2026-12-06 R2): the monthly close keeps its share for
     *                   the settlement
     */
    record Stay(long allocationId, long studentId, long termId, long roomId, Instant from, Instant to,
            boolean checkedOut, boolean noCheckOut) {
    }

    /** Stays in the Rooms that overlap the period from {@code from} (included) to {@code to} (excluded). */
    List<Stay> stays(Collection<Long> roomIds, Instant from, Instant to);

    /** Stays in the Rooms that ended without a check-out from {@code from} (included) to {@code before} (excluded). */
    List<Stay> endedWithoutCheckOut(Collection<Long> roomIds, Instant from, Instant before);

    /** The Allocations of the student's Stay that {@code allocationId} belongs to (its Utility Deposit is held for it). */
    List<Long> allocationsOfStay(long allocationId);
}
