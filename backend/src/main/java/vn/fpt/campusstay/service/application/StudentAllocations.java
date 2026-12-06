package vn.fpt.campusstay.service.application;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;

/**
 * Port implemented by Assignment, which owns Allocations: where an Application's
 * student was placed, for the student's Application and Home screens. Applications must
 * not read Assignment tables and Assignment already depends on Applications.
 */
public interface StudentAllocations {

    /** @param residentAt when the student became a resident (door code released or desk check-in), else null */
    record Placement(long allocationId, String room, String bed, String block, int floor, Instant allocatedAt,
            Instant residentAt) {
    }

    Optional<Placement> ofApplication(long applicationId);

    /** Active Bed currently held by the student in the given Term (including continuing stays). */
    Optional<Placement> ofStudent(long studentId, long termId);

    /** The Bed the student checked out of and when: their last Allocation of the Term, if it ended by a check-out. */
    record CheckedOut(Placement placement, Instant at) {
    }

    /** Empty while the student holds a Bed in the Term, or never checked out of it. */
    Optional<CheckedOut> checkedOutOf(long studentId, long termId);

    /** Of the given Applications, those whose stay is over: an Allocation ended and none is left that has not. */
    Set<Long> stayEnded(Collection<Long> applicationIds);

    /** The student already holds a Bed for the Term (a continuing resident uses requests, not an Application). */
    boolean holdsBed(long studentId, long termId);

    /** Students who hold a Bed for the Term (Admin › Who may apply counts them). */
    long holders(long termId);
}
