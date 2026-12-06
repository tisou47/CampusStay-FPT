-- Spec 2026-12-06 R7 and Maintenance charges: damage found after a record of an item is charged to the people who
-- lived with it since that record, once per record.
ALTER TABLE asg_handover_item ADD COLUMN baseline_at TIMESTAMPTZ;

CREATE TABLE asg_item_charge (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    furniture_item_id BIGINT       NOT NULL,
    baseline_at       TIMESTAMPTZ  NOT NULL,          -- the record the damage is measured from
    condition         VARCHAR(10)  NOT NULL,
    source            VARCHAR(12)  NOT NULL CHECK (source IN ('CHECK_IN', 'MAINTENANCE')),
    source_id         BIGINT       NOT NULL,
    amount            BIGINT       NOT NULL CHECK (amount >= 0),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT app_now(),
    CONSTRAINT ux_item_charge UNIQUE (furniture_item_id, baseline_at)
);
