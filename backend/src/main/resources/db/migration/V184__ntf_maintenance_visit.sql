-- =====================================================================
-- CampusStay FPT — V164: when Staff save the time they come to a Room for a
-- Maintenance Request, the students living there (and the reporter) are told
-- the time, so they can be in the Room (user decision 02/12/2026). Before,
-- they only got "{{title}}: {{status}}." without the time.
-- =====================================================================

INSERT INTO ntf_template (key, event, push, title_en, title_vi, body, body_vi, variables) VALUES
  ('MAINTENANCE_VISIT_PLANNED', 'Staff planned the time they come to a Room for a Maintenance Request', TRUE,
     'Repair visit · Room {{room}}', 'Lịch sửa chữa · Phòng {{room}}',
     'Staff will come to Room {{room}} on {{window}} for: {{title}}. Please be in the Room at that time.',
     'Nhân viên sẽ đến phòng {{room}} vào {{window}} để xử lý: {{title}}. Bạn vui lòng có mặt ở phòng vào giờ này.',
     '{title,room,window}')
ON CONFLICT (key) DO NOTHING;
