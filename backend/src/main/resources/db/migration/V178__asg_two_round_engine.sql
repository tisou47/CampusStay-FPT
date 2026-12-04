-- =====================================================================
-- CampusStay FPT — V178: two-round assignment, runs and held Allocations
-- (spec docs/superpowers/specs/2026-12-04-two-round-assignment-design.md §7).
-- A run belongs to round 1 or 2. A committed Block writes its Allocations as
-- HELD: they hold their Bed (unique indexes) but every read of ACTIVE
-- Allocations ignores them until the Manager publishes the round.
-- =====================================================================

ALTER TABLE asg_run ADD COLUMN round SMALLINT NOT NULL DEFAULT 1 CHECK (round IN (1, 2));

ALTER TABLE asg_allocation DROP CONSTRAINT asg_allocation_status_check;
ALTER TABLE asg_allocation ADD CONSTRAINT ck_alloc_status CHECK (status IN ('HELD', 'ACTIVE', 'ENDED', 'CANCELLED'));
ALTER TABLE asg_allocation DROP CONSTRAINT ck_alloc_ended;
ALTER TABLE asg_allocation ADD CONSTRAINT ck_alloc_ended CHECK ((status IN ('HELD', 'ACTIVE')) = (ended_at IS NULL));

DROP INDEX ux_alloc_bed_term;
CREATE UNIQUE INDEX ux_alloc_bed_term ON asg_allocation (bed_id, term_id) WHERE status IN ('HELD', 'ACTIVE');
DROP INDEX ux_alloc_student_term;
CREATE UNIQUE INDEX ux_alloc_student_term ON asg_allocation (student_id, term_id) WHERE status IN ('HELD', 'ACTIVE');

-- Reports never count an unpublished (HELD) Allocation.
CREATE OR REPLACE VIEW rpt_v_allocation AS
SELECT id, term_id, student_id, bed_id, status, allocated_at, checked_in_at, ended_at, end_reason, resident_at,
       code_released_at, source, renewal, fee_paid_at, stay_id
FROM asg_allocation
WHERE status <> 'HELD';
