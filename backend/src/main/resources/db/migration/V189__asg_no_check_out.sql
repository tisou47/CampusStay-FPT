-- =====================================================================
-- CampusStay FPT — V189: a student who does not check out by their deadline
-- (spec 2026-12-06-self-service-check-out-design.md R2). A job ends their
-- Allocation with NO_CHECK_OUT; the monthly close keeps their Utility share
-- for the settlement instead of issuing a Utility Invoice.
-- =====================================================================
ALTER TABLE asg_allocation DROP CONSTRAINT ck_alloc_end_reason;
ALTER TABLE asg_allocation ADD CONSTRAINT ck_alloc_end_reason CHECK (end_reason IN ('CHECK_OUT', 'ROOM_CHANGE',
    'SWAP', 'CANCELLED', 'TERM_END', 'FORFEIT', 'END_OF_STAY', 'NOT_EXTENDED', 'FEE_NOT_PAID', 'NOT_ENROLLED',
    'TERMINATED', 'MOVE', 'TEMPORARY', 'NO_CHECK_OUT'));

-- A month's Utility share of a stay that ended without a check-out, waiting for its settlement.
CREATE TABLE bil_deferred_utility (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    allocation_id BIGINT      NOT NULL,
    student_id    BIGINT      NOT NULL REFERENCES auth_user (id),
    period_id     BIGINT      NOT NULL REFERENCES bil_meter_period (id),
    room_id       BIGINT      NOT NULL,
    amount        BIGINT      NOT NULL CHECK (amount >= 0),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT app_now(),
    settled_at    TIMESTAMPTZ,
    UNIQUE (allocation_id, period_id)
);
CREATE INDEX ix_deferred_utility_open ON bil_deferred_utility (student_id) WHERE settled_at IS NULL;

-- A stay without a check-out is settled once (by the close covering its end, or a later one).
CREATE TABLE bil_no_check_out_settlement (
    allocation_id BIGINT PRIMARY KEY,
    settled_at    TIMESTAMPTZ NOT NULL DEFAULT app_now()
);
