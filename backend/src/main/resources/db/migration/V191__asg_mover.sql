-- A mover's Allocation of the Term they leave ends when they check out of the old Room, or at the check-out deadline
-- (spec 2026-12-06 R4, PR 3): it records the next-Term Allocation in another Room they move to. Such a stay is neither
-- settled at the check-out nor kept by the monthly close: the close bills both Rooms by time.
ALTER TABLE asg_allocation ADD COLUMN moved_to BIGINT REFERENCES asg_allocation (id);
