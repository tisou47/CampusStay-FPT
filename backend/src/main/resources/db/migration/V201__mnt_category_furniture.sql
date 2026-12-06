-- Student maintenance form (user decision 03/12/2026):
-- 1. Which furniture types each problem category is about. The form lists only the Room's items of the chosen
--    category (Electrical: the fan, the fridge, the water heater; Furniture: the bed, the wardrobe, the desk …), and
--    the API refuses an item of another category. A category without rows (Internet, Cleaning) has no item.
--    `location` is where an item of that type stands (MAINTENANCE_LOCATION code): choosing the item fills it in.
-- 2. Locations are grouped: in the student's Room (main area, bathroom, balcony) or outside it (corridor, common
--    area). The plain "Room" becomes "Sleeping and study area", so it no longer reads as "anywhere in the Room".
-- 3. The repair-visit notification also asks the student to be there to help and to confirm the fix.

CREATE TABLE mnt_category_furniture (
    category          VARCHAR(40) NOT NULL,                       -- cfg_lookup MAINTENANCE_CATEGORY code
    furniture_type_id BIGINT      NOT NULL REFERENCES inv_furniture_type (id) ON DELETE CASCADE,
    location          VARCHAR(40) NOT NULL DEFAULT 'ROOM',        -- cfg_lookup MAINTENANCE_LOCATION code
    PRIMARY KEY (category, furniture_type_id)
);

COMMENT ON TABLE mnt_category_furniture IS
    'Furniture types a maintenance category is about, and where an item of the type stands (student form).';

INSERT INTO mnt_category_furniture (category, furniture_type_id, location)
SELECT m.category, t.id, m.location
FROM (VALUES
        ('ELECTRICAL', 'FAN', 'ROOM'),
        ('ELECTRICAL', 'FRG', 'ROOM'),
        ('ELECTRICAL', 'WH', 'BATHROOM'),
        ('PLUMBING', 'WH', 'BATHROOM'),
        ('AIR_CONDITIONING', 'AC', 'ROOM'),
        ('FURNITURE', 'BED', 'ROOM'),
        ('FURNITURE', 'WRD', 'ROOM'),
        ('FURNITURE', 'DESK', 'ROOM')
     ) AS m (category, type_code, location)
JOIN inv_furniture_type t ON t.code = m.type_code
ON CONFLICT DO NOTHING;

-- Other: any furniture type, where its other rows place it (the bathroom for the water heater).
INSERT INTO mnt_category_furniture (category, furniture_type_id, location)
SELECT 'OTHER', t.id, COALESCE((SELECT MAX(c.location) FROM mnt_category_furniture c WHERE c.furniture_type_id = t.id), 'ROOM')
FROM inv_furniture_type t
ON CONFLICT DO NOTHING;

UPDATE cfg_lookup SET label = 'Sleeping and study area'
WHERE list_key = 'MAINTENANCE_LOCATION' AND code = 'ROOM' AND label = 'Room';

-- Only while the text is still the one V164 wrote (an Admin may have changed it since).
UPDATE ntf_template
SET body = 'Staff will come to Room {{room}} on {{window}} to repair: {{title}}. Please be in the Room at that time to let them in, help with the repair and confirm the fix when it is done.',
    body_vi = 'Nhân viên sẽ đến phòng {{room}} vào {{window}} để sửa: {{title}}. Bạn vui lòng có mặt ở phòng vào giờ này để mở cửa, hỗ trợ nhân viên và xác nhận đã sửa xong khi hoàn tất.'
WHERE key = 'MAINTENANCE_VISIT_PLANNED'
  AND body = 'Staff will come to Room {{room}} on {{window}} for: {{title}}. Please be in the Room at that time.';
