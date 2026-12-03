-- Free electricity and water per person per month (Review 1/2 feedback): a resident pays only the usage above it.
ALTER TABLE cfg_utility_policy
    ADD COLUMN free_kwh_per_person INTEGER NOT NULL DEFAULT 0 CHECK (free_kwh_per_person >= 0),
    ADD COLUMN free_m3_per_person  INTEGER NOT NULL DEFAULT 0 CHECK (free_m3_per_person >= 0);

-- FPT Hoa Lac figures.
UPDATE cfg_utility_policy SET free_kwh_per_person = 200, free_m3_per_person = 12 WHERE id = 1;
