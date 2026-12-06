-- =====================================================================
-- CampusStay FPT — V185: the student's check-out meter photos say which
-- meter they show. The student no longer types the readings: they send one
-- photo of the electricity meter and one of the water meter, and Staff read
-- the numbers from them at the desk. Older meter photos keep a NULL kind.
-- =====================================================================

ALTER TABLE asg_furniture_report_photo
    ADD COLUMN meter VARCHAR(16)
        CONSTRAINT ck_asg_furniture_report_photo_meter CHECK (meter IN ('ELECTRICITY', 'WATER'));

ALTER TABLE asg_furniture_report_photo
    ADD CONSTRAINT ck_asg_furniture_report_photo_meter_item CHECK (meter IS NULL OR furniture_item_id IS NULL);

-- one photo per meter and check-out: taking it again replaces it
CREATE UNIQUE INDEX ux_asg_furniture_report_photo_meter
    ON asg_furniture_report_photo (allocation_id, meter) WHERE meter IS NOT NULL;
