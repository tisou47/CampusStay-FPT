-- =====================================================================
-- CampusStay FPT — V177: two-round assignment, data (spec
-- docs/superpowers/specs/2026-12-04-two-round-assignment-design.md §4, §5, §10).
-- results_published_at keeps its name and now means the Round-1 publication
-- deadline, which is also when Round-2 registration opens. Old Terms keep
-- null Round-2 milestones: they have no Round 2.
-- =====================================================================

ALTER TABLE cfg_term
    ADD COLUMN round2_closes_at    TIMESTAMPTZ,
    ADD COLUMN round2_results_by   TIMESTAMPTZ,
    ADD COLUMN round1_published_at TIMESTAMPTZ,
    ADD COLUMN round2_published_at TIMESTAMPTZ;

ALTER TABLE app_application ADD COLUMN round SMALLINT NOT NULL DEFAULT 1 CHECK (round IN (1, 2));

-- Not placed: Round 1 found no full group or empty Room; the student chooses Round 2 or a refund.
ALTER TABLE app_application DROP CONSTRAINT ck_app_status;
ALTER TABLE app_application ADD CONSTRAINT ck_app_status CHECK (status IN ('DRAFT', 'AWAITING_ROOMMATE',
    'AWAITING_DEPOSIT', 'SUBMITTED', 'UNDER_REVIEW', 'APPROVED', 'WAITLISTED', 'NOT_PLACED', 'ALLOCATED', 'REJECTED',
    'CANCELLED', 'EXPIRED', 'FORFEITED'));
