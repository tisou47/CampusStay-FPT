package vn.fpt.campusstay.event;

/**
 * Assignment moved an Allocation to another Bed (a room change, a swap or an escalation): the old Allocation
 * ended and {@code toAllocationId} carries the stay on. Requests closes what was filed from the old one in the same
 * transaction.
 */
public record AllocationMoved(long fromAllocationId, long toAllocationId) {
}
