-- =====================================================================
-- CampusStay FPT — V163: clear criteria for the maintenance levels (user
-- decision 02/12/2026). The levels Admin configures (V161) now decide the
-- priority of every Maintenance Request on their own: Staff and Managers no
-- longer change it on the request, and saving a rule re-applies it to the
-- requests still open. To make that readable for the people who inspect and
-- repair, each level gets its criteria, a student's request is ranked by its
-- repair category, and each furniture condition gets its signs per type.
-- Staff and Managers read all of it on Maintenance › Maintenance levels.
-- =====================================================================

-- 1 · What each level means, shown next to it everywhere.
ALTER TABLE mnt_priority_level ADD COLUMN description VARCHAR(500) NOT NULL DEFAULT '';
ALTER TABLE mnt_severity_level ADD COLUMN description VARCHAR(500) NOT NULL DEFAULT '';

UPDATE mnt_priority_level SET description = CASE code
    WHEN 'HIGH' THEN 'Nguy hiểm hoặc làm cả phòng không sinh hoạt được: mất điện, chập/cháy điện, ổ cắm hở, rò rỉ - vỡ ống nước, đứt cáp/ống cấp nước, mất nước, ngập, máy nước nóng hỏng, khóa cửa hỏng. Xử lý ngay theo hạn SLA khẩn của tòa.'
    WHEN 'MEDIUM' THEN 'Hư hỏng nội thất, thiết bị không liên quan điện - nước - an toàn: giường, tủ, bàn hư hơn một nửa hoặc mất; máy lạnh, quạt, tủ lạnh không chạy; mạng chập chờn. Sinh viên vẫn ở được.'
    WHEN 'LOW' THEN 'Vấn đề nhỏ, không ảnh hưởng sinh hoạt: nội thất hư một phần (trầy, lỏng ốc, bong sơn), vệ sinh, thẩm mỹ, các việc khác có thể gộp vào lần sửa sau.'
    ELSE description END
WHERE description = '';

UPDATE mnt_severity_level SET description = CASE code
    WHEN 'CRITICAL' THEN 'Không đạt gây nguy hiểm hoặc mất điện, nước: hệ thống điện, ổ cắm, aptomat, đường ống, vòi, bồn cầu rò rỉ, khóa cửa, thiết bị PCCC.'
    WHEN 'MAJOR' THEN 'Không đạt làm một chức năng của phòng không dùng được nhưng không nguy hiểm: nội thất gãy, thiết bị không chạy, cửa sổ không đóng được.'
    WHEN 'MINOR' THEN 'Không đạt nhưng vẫn dùng được: trầy xước, lỏng ốc, bong tróc, bóng đèn phụ cháy.'
    WHEN 'TRIVIAL' THEN 'Chỉ ghi nhận, không ảnh hưởng sử dụng: vệ sinh, thẩm mỹ, nhãn mờ.'
    ELSE description END
WHERE description = '';

-- 2 · Student requests ranked by repair category (cfg_lookup MAINTENANCE_CATEGORY) and urgency.
--     A rule without a category is the default for "any category".
ALTER TABLE mnt_priority_rule ADD COLUMN category VARCHAR(40);
ALTER TABLE mnt_priority_rule DROP CONSTRAINT ck_mnt_rule_shape;
ALTER TABLE mnt_priority_rule ADD CONSTRAINT ck_mnt_rule_shape CHECK (
    (kind = 'STUDENT' AND urgency IS NOT NULL AND furniture_type_id IS NULL AND condition IS NULL)
    OR (kind = 'FURNITURE' AND urgency IS NULL AND category IS NULL AND condition IS NOT NULL));
DROP INDEX ux_mnt_rule_student;
CREATE UNIQUE INDEX ux_mnt_rule_student ON mnt_priority_rule (coalesce(category, ''), urgency) WHERE kind = 'STUDENT';

INSERT INTO mnt_priority_rule (kind, category, urgency, priority_code)
SELECT 'STUDENT', v.category, v.urgency, v.priority
FROM (VALUES
    ('ELECTRICAL', 'NORMAL', 'HIGH'), ('ELECTRICAL', 'URGENT', 'HIGH'),
    ('PLUMBING', 'NORMAL', 'HIGH'), ('PLUMBING', 'URGENT', 'HIGH'),
    ('AIR_CONDITIONING', 'NORMAL', 'MEDIUM'), ('AIR_CONDITIONING', 'URGENT', 'HIGH'),
    ('FURNITURE', 'NORMAL', 'MEDIUM'), ('FURNITURE', 'URGENT', 'MEDIUM'),
    ('INTERNET', 'NORMAL', 'MEDIUM'), ('INTERNET', 'URGENT', 'MEDIUM'),
    ('CLEANING', 'NORMAL', 'LOW'), ('CLEANING', 'URGENT', 'MEDIUM'),
    ('OTHER', 'NORMAL', 'LOW'), ('OTHER', 'URGENT', 'MEDIUM')) AS v (category, urgency, priority)
WHERE EXISTS (SELECT 1 FROM mnt_priority_level p WHERE p.code = v.priority AND p.active)
  AND EXISTS (SELECT 1 FROM cfg_lookup l WHERE l.list_key = 'MAINTENANCE_CATEGORY' AND l.code = v.category);

-- 3 · Furniture: a worn item is minor; the water heater (electricity and water) is pressing. Only rules still at
--     their V161 seed change.
UPDATE mnt_priority_rule SET priority_code = 'LOW', updated_at = app_now()
WHERE kind = 'FURNITURE' AND furniture_type_id IS NULL AND condition = 'WORN' AND priority_code = 'MEDIUM'
  AND EXISTS (SELECT 1 FROM mnt_priority_level WHERE code = 'LOW' AND active);

INSERT INTO mnt_priority_rule (kind, furniture_type_id, condition, priority_code)
SELECT 'FURNITURE', t.id, v.condition, v.priority
FROM inv_furniture_type t
JOIN (VALUES ('WH', 'WORN', 'MEDIUM'), ('WH', 'DAMAGED', 'HIGH'), ('WH', 'MISSING', 'HIGH'))
    AS v (type_code, condition, priority) ON v.type_code = t.code
WHERE EXISTS (SELECT 1 FROM mnt_priority_level p WHERE p.code = v.priority AND p.active)
ON CONFLICT DO NOTHING;

-- 4 · The signs of each condition, by furniture type (NULL = any type): what Worn, Damaged and Missing look like.
CREATE TABLE mnt_condition_sign (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    furniture_type_id BIGINT       REFERENCES inv_furniture_type (id) ON DELETE CASCADE,
    condition         VARCHAR(10)  NOT NULL CHECK (condition IN ('WORN', 'DAMAGED', 'MISSING')),
    description       VARCHAR(300) NOT NULL,
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT app_now()
);
CREATE UNIQUE INDEX ux_mnt_condition_sign ON mnt_condition_sign (coalesce(furniture_type_id, 0), condition);

INSERT INTO mnt_condition_sign (furniture_type_id, condition, description) VALUES
  (NULL, 'WORN', 'Còn dùng bình thường, chỉ hao mòn bề mặt: trầy xước, bong sơn, lỏng ốc, kẹt nhẹ.'),
  (NULL, 'DAMAGED', 'Hư hơn một nửa: gãy, nứt, cong vênh hoặc chỉ dùng được một phần chức năng.'),
  (NULL, 'MISSING', 'Hư hoàn toàn hoặc không còn trong phòng: không thể sử dụng, cần thay mới.');

INSERT INTO mnt_condition_sign (furniture_type_id, condition, description)
SELECT t.id, v.condition, v.description
FROM inv_furniture_type t
JOIN (VALUES
    ('BED', 'WORN', 'Khung trầy, kêu cót két, nệm/ván xẹp nhẹ, vẫn nằm được an toàn.'),
    ('BED', 'DAMAGED', 'Ván nứt/gãy, thanh giường cong, thang hoặc lan can giường tầng lỏng, nằm không an toàn.'),
    ('BED', 'MISSING', 'Khung gãy không nằm được, hoặc thiếu giường, thiếu ván.'),
    ('WRD', 'WORN', 'Cánh tủ trầy, bản lề kêu, tay nắm lỏng, vẫn đóng mở và khóa được.'),
    ('WRD', 'DAMAGED', 'Cánh tủ xệ không đóng được, bản lề gãy, khóa tủ hỏng, ngăn kệ gãy.'),
    ('WRD', 'MISSING', 'Tủ đổ vỡ không dùng được hoặc không còn trong phòng.'),
    ('DESK', 'WORN', 'Mặt bàn trầy, bong mép, chân bàn hơi lung lay.'),
    ('DESK', 'DAMAGED', 'Mặt bàn nứt, chân gãy hoặc lung lay mạnh, ngăn kéo gãy.'),
    ('DESK', 'MISSING', 'Bàn gãy không dùng được hoặc không còn trong phòng.'),
    ('FAN', 'WORN', 'Quạt chạy nhưng kêu, rung nhẹ, cánh bám bẩn.'),
    ('FAN', 'DAMAGED', 'Quạt chỉ chạy một số tốc độ, rung lắc mạnh, công tắc/hộp số hỏng.'),
    ('FAN', 'MISSING', 'Quạt không chạy, mô-tơ cháy, hoặc không còn trong phòng.'),
    ('AC', 'WORN', 'Máy lạnh chạy nhưng kém lạnh, có tiếng ồn, remote trầy.'),
    ('AC', 'DAMAGED', 'Chảy nước dàn lạnh, không lạnh, báo lỗi, mất remote.'),
    ('AC', 'MISSING', 'Không lên nguồn, hỏng block/board, hoặc không còn trong phòng.'),
    ('WH', 'WORN', 'Nước nóng chậm, đèn báo mờ, vỏ ố; không rò điện, không rò nước.'),
    ('WH', 'DAMAGED', 'Rò nước, không nóng, nhảy aptomat hoặc có dấu hiệu rò điện: báo ngay.'),
    ('WH', 'MISSING', 'Không hoạt động, cháy điện trở/board, hoặc không còn trong phòng.'),
    ('FRG', 'WORN', 'Tủ lạnh chạy nhưng kém lạnh, ron cửa hở nhẹ, kêu to.'),
    ('FRG', 'DAMAGED', 'Không lạnh ngăn mát hoặc ngăn đá, chảy nước, cửa không đóng kín.'),
    ('FRG', 'MISSING', 'Không lên nguồn, hỏng block, hoặc không còn trong phòng.'))
    AS v (type_code, condition, description) ON v.type_code = t.code
ON CONFLICT DO NOTHING;

-- 5 · What gave each request its priority, so a changed rule can be re-applied to the requests still open:
--     a failed checklist item's severity, or a furniture item's condition (a student's request uses its category
--     and urgency, which it already keeps).
ALTER TABLE mnt_request ADD COLUMN rule_severity VARCHAR(8) REFERENCES mnt_severity_level (code);
ALTER TABLE mnt_request ADD COLUMN rule_condition VARCHAR(10) CHECK (rule_condition IN ('WORN', 'DAMAGED', 'MISSING'));

UPDATE mnt_request m SET rule_severity = i.severity
FROM mnt_inspection_result r JOIN mnt_checklist_item i ON i.id = r.item_id
WHERE r.created_request_id = m.id;

UPDATE mnt_request m SET rule_condition = c.condition
FROM mnt_inspection_room_check c
WHERE c.created_request_id = m.id AND c.condition IN ('WORN', 'DAMAGED', 'MISSING');

UPDATE mnt_request SET rule_condition = 'MISSING'
WHERE rule_condition IS NULL AND rule_severity IS NULL AND source = 'STAFF' AND furniture_item_id IS NOT NULL
  AND title LIKE '% is missing';
