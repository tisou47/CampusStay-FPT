-- =====================================================================
-- CampusStay FPT — V190: Staff flag a check-out report and verify it with
-- their own record (spec 2026-12-06-self-service-check-out-design.md R5, R6).
-- =====================================================================
ALTER TABLE asg_check_out
    ADD COLUMN flagged_at  TIMESTAMPTZ,
    ADD COLUMN flagged_by  BIGINT REFERENCES auth_user (id),
    ADD COLUMN flag_note   VARCHAR(500),
    ADD COLUMN verified_at TIMESTAMPTZ,
    ADD COLUMN verified_by BIGINT REFERENCES auth_user (id),
    ADD CONSTRAINT ck_checkout_verified CHECK (verified_at IS NULL OR flagged_at IS NOT NULL);

INSERT INTO cfg_parameter (key, section, label, value_type, value, helper, sort_order, used_in) VALUES
  ('checkout.verify_limit_days', 'Room handover',
     'Days Staff have to verify a flagged check-out report (after them the report stands)',
     'INT', '30', NULL, 323, 'Check-out refunds')
ON CONFLICT (key) DO NOTHING;

-- Staff's record of a Room at the turnover (R5): it verifies the check-out reports of that Room it contradicts.
CREATE TABLE asg_room_record (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    room_id     BIGINT      NOT NULL,
    term_id     BIGINT      NOT NULL REFERENCES cfg_term (id),
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT app_now(),
    recorded_by BIGINT      NOT NULL REFERENCES auth_user (id),
    UNIQUE (room_id, term_id)
);
