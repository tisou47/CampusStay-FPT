-- =====================================================================
-- Demo data — Maintenance (MNT): S28's urgent request (air conditioner,
-- named on the request) is an hour from its SLA deadline, S29's is a day
-- overdue and unassigned; residents of every Block reported and closed
-- requests during Term N, and a few are open now.
-- =====================================================================
-- In stage D (Term N+1 is in stay) a request reported since Term N+1 started belongs to Term N+1.

INSERT INTO mnt_request (code, term_id, room_id, bed_id, building_id, room_code, reporter_id, source, title, description,
                         category, location, urgency, priority, staff_may_enter, status, assignee_id, sla_due_at,
                         reported_at, furniture_item_id)
SELECT 'MR-DEMO-S' || v.n, CASE WHEN t.stage = 'D' AND t.now - v.ago >= t.x_start THEN t.x_id ELSE t.n_id END, d.room_id, d.bed_id, d.building_id, d.room_code, d.student_id, 'STUDENT', v.title,
       v.description, v.category, v.location, v.urgency, CASE v.urgency WHEN 'URGENT' THEN 'HIGH' ELSE 'MEDIUM' END,
       TRUE, v.status, (SELECT id FROM demo_staff WHERE account = v.assignee), t.now + v.due, t.now - v.ago,
       CASE WHEN v.furniture THEN (SELECT i.id FROM inv_furniture_item i JOIN inv_furniture_type ft
                                     ON ft.id = i.furniture_type_id
                                   WHERE i.room_id = d.room_id AND ft.code = 'AC' ORDER BY i.asset_code LIMIT 1) END
FROM (VALUES (1, 'S28', 'Air conditioner leaks water onto the desk',
              'Water drips from the indoor unit since last night; we put a bucket under it.', 'AIR_CONDITIONING',
              'ROOM', 'URGENT', 'ASSIGNED', 'staffa02', interval '7 hours', interval '1 hour', TRUE),
             (2, 'S29', 'Bathroom light flickers and goes off',
              'The light over the mirror flickers for a few minutes and then goes off.', 'ELECTRICAL', 'BATHROOM',
              'NORMAL', 'SUBMITTED', NULL, interval '4 days', interval '-1 day', FALSE)) v
     (n, scenario, title, description, category, location, urgency, status, assignee, ago, due, furniture)
JOIN demo_res d ON d.scenario = v.scenario CROSS JOIN demo_t t;

-- History of Term N in every Block (closed), and six still open.
INSERT INTO mnt_request (code, term_id, room_id, bed_id, building_id, room_code, reporter_id, source, title, description,
                         category, location, urgency, priority, staff_may_enter, status, assignee_id, sla_due_at,
                         reported_at, resolved_at, closed_at, confirmed_fixed)
SELECT 'MR-DEMO-H' || x.n, CASE WHEN t.stage = 'D' AND x.reported >= t.x_start THEN t.x_id ELSE t.n_id END, x.room_id, x.bed_id, x.building_id, x.room_code, x.student_id, 'STUDENT', p.title,
       p.description, p.category, p.location, 'NORMAL', 'MEDIUM', TRUE,
       CASE WHEN x.n <= 6 THEN CASE WHEN x.n % 2 = 0 THEN 'IN_PROGRESS' ELSE 'ASSIGNED' END ELSE 'CLOSED' END,
       (SELECT id FROM demo_staff WHERE account = 'staff' || lower(x.block) || '02'),
       x.reported + interval '72 hours', x.reported,
       CASE WHEN x.n > 6 THEN x.reported + interval '1 day' END, CASE WHEN x.n > 6 THEN x.reported + interval '2 days' END,
       CASE WHEN x.n > 6 THEN TRUE END
FROM (SELECT d.*, row_number() OVER (ORDER BY d.h, d.student_id) AS n,
             CASE WHEN row_number() OVER (ORDER BY d.h, d.student_id) <= 6
                  THEN t.now - interval '1 hour' * (5 + d.h % 40)
                  ELSE least(t.n_start + interval '1 day' * (3 + d.h % 90), t.now - interval '3 days') END AS reported
      FROM demo_res d CROSS JOIN demo_t t WHERE d.scenario IS NULL AND d.h % 37 = 0) x
CROSS JOIN demo_t t
JOIN (VALUES (0, 'Desk lamp does not turn on', 'The lamp on the desk of Bed A stopped working.', 'ELECTRICAL', 'ROOM'),
             (1, 'Shower drains slowly', 'Water stays in the shower for a long time.', 'PLUMBING', 'BATHROOM'),
             (2, 'Wardrobe door hinge broken', 'The left door of the wardrobe hangs loose.', 'FURNITURE', 'ROOM'),
             (3, 'Wi-Fi drops every evening', 'The connection drops between 20:00 and 23:00.', 'INTERNET', 'ROOM'),
             (4, 'Air conditioner is noisy', 'The unit makes a loud rattling noise at night.', 'AIR_CONDITIONING', 'ROOM'),
             (5, 'Balcony door does not lock', 'The lock of the balcony door does not catch.', 'OTHER', 'BALCONY'))
     p (k, title, description, category, location) ON p.k = x.n % 6
LIMIT 40;

UPDATE mnt_request SET code = 'MR-' || lpad(id::text, greatest(6, length(id::text)), '0') WHERE code LIKE 'MR-DEMO-%';

INSERT INTO mnt_request_event (request_id, actor_id, actor_role, text, internal, at)
SELECT id, reporter_id, 'STUDENT', 'Request submitted', FALSE, reported_at FROM mnt_request;

INSERT INTO mnt_request_event (request_id, actor_id, actor_role, text, internal, at)
SELECT r.id, NULL, NULL, 'Assigned to ' || u.display_name || ' (routing rule)', FALSE, r.reported_at + interval '5 minutes'
FROM mnt_request r JOIN auth_user u ON u.id = r.assignee_id;

INSERT INTO mnt_request_event (request_id, actor_id, actor_role, text, internal, at)
SELECT r.id, r.assignee_id, 'STAFF', 'Status: In progress', FALSE, r.reported_at + interval '2 hours'
FROM mnt_request r WHERE r.status = 'IN_PROGRESS' OR r.resolved_at IS NOT NULL;

INSERT INTO mnt_request_event (request_id, actor_id, actor_role, text, internal, at)
SELECT r.id, r.assignee_id, 'STAFF', 'Status: Resolved', FALSE, r.resolved_at FROM mnt_request r WHERE r.resolved_at IS NOT NULL;

INSERT INTO mnt_request_event (request_id, actor_id, actor_role, text, message, internal, at)
SELECT r.id, r.reporter_id, 'STUDENT', 'Status: Closed', 'Fixed, thank you!', FALSE, r.closed_at
FROM mnt_request r WHERE r.closed_at IS NOT NULL;

-- ---------- pre-arrival inspection of Block A, floor 9 (S40–S46) ----------
-- Published dormitory checklists and a pre-arrival schedule of manager01 for Block A; its run is assigned to
-- staffa01: A-901 … A-905 and A-907 were inspected three days ago (every item Good, meters read), so every student
-- who files a check-in inventory there has a report 1; A-906, empty, is still to do (inspected live in the demo). The
-- meters are the record the students' inventories are compared with.
INSERT INTO mnt_checklist (family_key, name, version, status, published_at, updated_at)
SELECT v.family_key, v.name, 1, 'PUBLISHED', t.now - interval '30 days', t.now - interval '30 days'
FROM demo_t t
CROSS JOIN (VALUES ('DEMO_TURNOVER',        'Kiểm tra bàn giao & chuyển kỳ'),
                   ('CL_FIRE_SAFETY',       'Kiểm tra an toàn PCCC & điện'),
                   ('CL_PLUMBING_AC',       'Kiểm tra điện lạnh & cấp thoát nước'),
                   ('CL_HYGIENE_FURNITURE', 'Kiểm tra nội thất & vệ sinh định kỳ')) v (family_key, name)
WHERE NOT EXISTS (SELECT 1 FROM mnt_checklist c WHERE c.family_key = v.family_key);

INSERT INTO mnt_checklist_item (checklist_id, label, category, severity, sort_order)
SELECT c.id, v.label, v.category, v.severity, v.n
FROM mnt_checklist c
-- "Kiểm tra bàn giao & chuyển kỳ" (DEMO_TURNOVER) has no general items: a pre-arrival inspection records each
-- furniture item of the Room and the meters (the Room's own checks), the record new residents are compared with.
JOIN (VALUES ('CL_FIRE_SAFETY', 1, 'Đầu báo khói và thiết bị báo cháy hoạt động tốt', 'ELECTRICAL', 'CRITICAL'),
             ('CL_FIRE_SAFETY', 2, 'Aptomat, ổ cắm và công tắc điện an toàn, không đánh lửa', 'ELECTRICAL', 'MAJOR'),
             ('CL_FIRE_SAFETY', 3, 'Không có thiết bị nấu nướng hoặc vật dễ cháy nổ trái quy định', 'OTHER', 'CRITICAL'),
             ('CL_FIRE_SAFETY', 4, 'Lối thoát hiểm và cửa ban công thông thoáng', 'OTHER', 'MAJOR'),
             ('CL_PLUMBING_AC', 1, 'Máy điều hòa làm mát tốt, ống thoát nước không rò rỉ', 'AIR_CONDITIONING', 'MAJOR'),
             ('CL_PLUMBING_AC', 2, 'Bình nóng lạnh và quạt trần vận hành êm, an toàn', 'ELECTRICAL', 'MAJOR'),
             ('CL_PLUMBING_AC', 3, 'Phễu thoát sàn nhà tắm và bồn rửa thoát nước nhanh', 'PLUMBING', 'MINOR'),
             ('CL_HYGIENE_FURNITURE', 1, 'Giường tầng, bàn học, ghế và tủ quần áo nguyên vẹn, chắc chắn', 'FURNITURE', 'MINOR'),
             ('CL_HYGIENE_FURNITURE', 2, 'Phòng ở, nhà vệ sinh và ban công sạch sẽ, gọn gàng', 'CLEANING', 'TRIVIAL'),
             ('CL_HYGIENE_FURNITURE', 3, 'Tường, trần và sàn phòng không ẩm mốc hoặc bong tróc', 'OTHER', 'MINOR'))
     v (family_key, n, label, category, severity) ON v.family_key = c.family_key
WHERE NOT EXISTS (SELECT 1 FROM mnt_checklist_item i WHERE i.checklist_id = c.id);

-- More published checklists, so a schedule has real choices: a full pre-arrival check (the record new residents'
-- inventories are compared with), security and door codes, bathrooms, and the network. Each item is added once.
INSERT INTO mnt_checklist (family_key, name, version, status, published_at, updated_at)
SELECT v.family_key, v.name, 1, 'PUBLISHED', {{now}} - interval '20 days', {{now}} - interval '20 days'
FROM (VALUES ('CL_PRE_ARRIVAL', 'Kiểm tra phòng trước khi giao cho sinh viên mới'),
             ('CL_SECURITY',    'Kiểm tra an ninh, khóa cửa & mã cửa'),
             ('CL_BATHROOM',    'Kiểm tra nhà vệ sinh & nhà tắm'),
             ('CL_NETWORK',     'Kiểm tra mạng Wi-Fi & thiết bị điện tử')) v (family_key, name)
WHERE NOT EXISTS (SELECT 1 FROM mnt_checklist c WHERE c.family_key = v.family_key);

INSERT INTO mnt_checklist_item (checklist_id, label, category, severity, sort_order)
SELECT c.id, v.label, v.category, v.severity, v.n
FROM mnt_checklist c
JOIN (VALUES ('CL_PRE_ARRIVAL', 1, 'Đèn chiếu sáng, đèn bàn học và công tắc hoạt động tốt', 'ELECTRICAL', 'MAJOR'),
             ('CL_PRE_ARRIVAL', 2, 'Ổ cắm điện đủ số lượng, không lỏng hoặc cháy xém', 'ELECTRICAL', 'MAJOR'),
             ('CL_PRE_ARRIVAL', 3, 'Máy điều hòa bật được, làm mát, có điều khiển', 'AIR_CONDITIONING', 'MAJOR'),
             ('CL_PRE_ARRIVAL', 4, 'Bình nóng lạnh có điện và ra nước nóng', 'ELECTRICAL', 'MAJOR'),
             ('CL_PRE_ARRIVAL', 5, 'Vòi nước, vòi sen và bồn cầu không rò rỉ', 'PLUMBING', 'MAJOR'),
             ('CL_PRE_ARRIVAL', 6, 'Khóa mã cửa nhận mã mới và cửa đóng kín', 'OTHER', 'CRITICAL'),
             ('CL_PRE_ARRIVAL', 7, 'Cửa sổ, rèm và lưới chống muỗi nguyên vẹn', 'OTHER', 'MINOR'),
             ('CL_PRE_ARRIVAL', 8, 'Tường, trần và sàn sạch, không ẩm mốc hoặc nứt', 'OTHER', 'MINOR'),
             ('CL_PRE_ARRIVAL', 9, 'Phòng đã được vệ sinh, không còn đồ của người ở trước', 'CLEANING', 'MINOR'),
             ('CL_PRE_ARRIVAL', 10, 'Bảng nội quy và sơ đồ thoát hiểm còn trên cửa', 'OTHER', 'TRIVIAL'),
             ('CL_SECURITY', 1, 'Khóa mã cửa hoạt động, pin còn trên 20 %', 'OTHER', 'CRITICAL'),
             ('CL_SECURITY', 2, 'Cửa chính tự đóng, bản lề và tay nắm chắc chắn', 'OTHER', 'MAJOR'),
             ('CL_SECURITY', 3, 'Chốt cửa sổ và cửa ban công khóa được', 'OTHER', 'MAJOR'),
             ('CL_SECURITY', 4, 'Không có thiết bị lạ gắn vào khóa hoặc ổ điện', 'OTHER', 'CRITICAL'),
             ('CL_BATHROOM', 1, 'Bồn cầu xả nước mạnh, không chảy liên tục', 'PLUMBING', 'MAJOR'),
             ('CL_BATHROOM', 2, 'Vòi sen và vòi lavabo đủ áp lực, không rò rỉ', 'PLUMBING', 'MAJOR'),
             ('CL_BATHROOM', 3, 'Quạt thông gió nhà tắm hoạt động', 'ELECTRICAL', 'MINOR'),
             ('CL_BATHROOM', 4, 'Gương, kệ và móc treo chắc chắn', 'FURNITURE', 'TRIVIAL'),
             ('CL_BATHROOM', 5, 'Nhà tắm khô ráo, không nấm mốc, thoát sàn nhanh', 'CLEANING', 'MINOR'),
             ('CL_NETWORK', 1, 'Wi-Fi của tầng bắt được trong phòng, tốc độ ổn định', 'INTERNET', 'MAJOR'),
             ('CL_NETWORK', 2, 'Ổ mạng dây (LAN) ở bàn học hoạt động', 'INTERNET', 'MINOR'),
             ('CL_NETWORK', 3, 'Không có bộ phát Wi-Fi tự lắp gây nhiễu', 'INTERNET', 'MINOR'))
     v (family_key, n, label, category, severity) ON v.family_key = c.family_key
WHERE c.family_key IN ('CL_PRE_ARRIVAL', 'CL_SECURITY', 'CL_BATHROOM', 'CL_NETWORK')
  AND NOT EXISTS (SELECT 1 FROM mnt_checklist_item i WHERE i.checklist_id = c.id AND i.label = v.label);

INSERT INTO mnt_inspection_schedule (building_id, name, checklist_family, scope, repeat, assignee_id, due_within_days,
                                     create_requests, notify_residents, next_run_at, status, created_at, kind)
SELECT b.id, 'Kiểm tra phòng trước nhận phòng · Tòa A', 'DEMO_TURNOVER', 'INCOMING', 'ONCE',
       (SELECT id FROM demo_staff WHERE account = 'staffa02'), 4, TRUE, FALSE, NULL, 'ACTIVE', t.now - interval '3 days',
       'PRE_ARRIVAL'
FROM inv_building b CROSS JOIN demo_t t WHERE b.code = 'A' AND t.stage <> 'D';

INSERT INTO mnt_inspection_run (schedule_id, building_id, checklist_id, run_date, due_at, inspector_id, status,
                                created_at)
SELECT s.id, s.building_id, c.id, t.today - 3, ((t.today + 2) + TIME '00:00') AT TIME ZONE 'Asia/Ho_Chi_Minh',
       s.assignee_id, 'IN_PROGRESS', t.now - interval '3 days'
FROM mnt_inspection_schedule s CROSS JOIN demo_t t
JOIN mnt_checklist c ON c.family_key = 'DEMO_TURNOVER' AND c.status = 'PUBLISHED'
WHERE s.name = 'Kiểm tra phòng trước nhận phòng · Tòa A';

INSERT INTO mnt_inspection_room (run_id, room_id, status, inspected_at, electricity, water, inspected_by)
-- Every Room a floor-9 student receives was inspected (report 1) before the student filed; A-906, empty, waits for
-- staffa02 (the live part of the demo).
SELECT ru.id, r.room_id, CASE WHEN r.code = 'A-906' THEN 'PENDING' ELSE 'INSPECTED' END,
       CASE WHEN r.code <> 'A-906' THEN t.now - interval '3 days' END,
       CASE WHEN r.code <> 'A-906' THEN coalesce(h.meter_e, (1000 + (r.room_id % 97) * 7 + 80)::numeric(10,1)) END,
       CASE WHEN r.code <> 'A-906' THEN coalesce(h.meter_w, (30 + r.room_id % 40 + 6)::numeric(10,1)) END,
       CASE WHEN r.code <> 'A-906' THEN ru.inspector_id END
FROM mnt_inspection_run ru JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id
CROSS JOIN demo_t t
JOIN demo_rooms r ON r.code IN ('A-901', 'A-902', 'A-903', 'A-904', 'A-905', 'A-906', 'A-907')
LEFT JOIN (SELECT DISTINCT room_id, meter_e, meter_w FROM demo_handover) h ON h.room_id = r.room_id
WHERE s.name = 'Kiểm tra phòng trước nhận phòng · Tòa A' AND t.stage <> 'D';

INSERT INTO mnt_inspection_result (inspection_room_id, item_id, result)
SELECT ir.id, ci.id, 'PASS'
FROM mnt_inspection_room ir JOIN mnt_inspection_run ru ON ru.id = ir.run_id
JOIN mnt_checklist_item ci ON ci.checklist_id = ru.checklist_id
WHERE ir.status = 'INSPECTED';

-- A pre-arrival Room is empty: no "people" check, only its furniture.
INSERT INTO mnt_inspection_room_check (inspection_room_id, check_key, result, condition)
SELECT ir.id, 'FURNITURE:' || i.id, 'PASS', 'GOOD'
FROM mnt_inspection_room ir JOIN inv_furniture_item i ON i.room_id = ir.room_id AND i.status <> 'DISPOSED'
WHERE ir.status = 'INSPECTED';

-- ---------- check-in week (D): the pre-arrival inspection of every Block ----------
-- Between Term N's check-out deadline and Term N+1's check-in start, each Block's Maintenance Technician (staff<block>02)
-- inspected the Rooms new residents receive (Managers scheduled it once, scope "Rooms new residents will receive") and sent
-- the results the day before check-in opened. The Room of D9 was not reachable: its new residents have no record.
INSERT INTO mnt_inspection_schedule (building_id, name, checklist_family, scope, repeat, assignee_id, due_within_days,
                                     create_requests, notify_residents, next_run_at, status, created_at, kind)
SELECT b.id, 'Kiểm tra phòng trước nhận phòng · Tòa ' || b.code, 'DEMO_TURNOVER', 'INCOMING', 'ONCE',
       CASE WHEN b.code = 'A' THEN NULL
            ELSE (SELECT id FROM demo_staff WHERE account = 'staff' || lower(b.code) || '02') END,
       2, TRUE, FALSE, NULL, 'ACTIVE',
       ((t.n_end - 5) + TIME '10:00') AT TIME ZONE 'Asia/Ho_Chi_Minh', 'PRE_ARRIVAL'
FROM inv_building b CROSS JOIN demo_t t
WHERE t.stage = 'D' AND b.id IN (SELECT DISTINCT building_id FROM demo_checkin);

-- Recurring monthly electrical & fire safety inspection schedule for every Block (assigned to the second Maintenance Technician, staff<block>04),
-- so the "Next run" (Đợt tới) column always shows the upcoming scheduled date.
INSERT INTO mnt_inspection_schedule (building_id, name, checklist_family, scope, repeat, assignee_id, due_within_days,
                                     create_requests, notify_residents, next_run_at, status, created_at, kind)
SELECT b.id, 'Kiểm tra định kỳ điện nước & PCCC · Tòa ' || b.code, 'CL_FIRE_SAFETY', 'OCCUPIED', 'MONTHLY',
       (SELECT id FROM demo_staff WHERE account = 'staff' || lower(b.code) || '04'), 5, TRUE, TRUE,
       ((t.today + 7) + TIME '06:00') AT TIME ZONE 'Asia/Ho_Chi_Minh', 'ACTIVE', t.now - interval '2 days', 'PERIODIC'
FROM inv_building b CROSS JOIN demo_t t
WHERE b.code BETWEEN 'A' AND 'H';

-- Report 1 of the turnover: done before check-in opened and sent to the Managers the day before (user decision
-- 25/11/2026: every Room new residents receive is inspected before they get the code on the check-in day).
INSERT INTO mnt_inspection_run (schedule_id, building_id, checklist_id, run_date, due_at, inspector_id, status,
                                submitted_at, created_at)
SELECT s.id, s.building_id, c.id, t.n_end + 1, ((t.x_ci_start - 1) + TIME '23:59') AT TIME ZONE 'Asia/Ho_Chi_Minh',
       coalesce(s.assignee_id, (SELECT id FROM demo_staff WHERE account = 'staff' || lower(b.code) || '02')),
       'SUBMITTED', ((t.x_ci_start - 1) + TIME '18:00') AT TIME ZONE 'Asia/Ho_Chi_Minh',
       ((t.n_end + 1) + TIME '06:00') AT TIME ZONE 'Asia/Ho_Chi_Minh'
FROM mnt_inspection_schedule s CROSS JOIN demo_t t
JOIN inv_building b ON b.id = s.building_id
JOIN mnt_checklist c ON c.family_key = 'DEMO_TURNOVER' AND c.status = 'PUBLISHED'
WHERE t.stage = 'D' AND s.name LIKE 'Kiểm tra phòng trước nhận phòng · Tòa %';

-- Every Room was inspected on n_end + 1 or n_end + 2 (furniture and meters): Staff hold every door code, so no Room is
-- left "not reachable".
INSERT INTO mnt_inspection_room (run_id, room_id, status, inspected_at, electricity, water, inspected_by)
SELECT ru.id, r.room_id,
       'INSPECTED',
       ((t.n_end + 1 + abs(hashtext('day' || r.room_id)) % 2) + TIME '09:00') AT TIME ZONE 'Asia/Ho_Chi_Minh'
           + interval '4 minutes' * (abs(hashtext('min' || r.room_id)) % 120),
       m.e, m.w,
       ru.inspector_id
FROM (SELECT DISTINCT room_id, building_id FROM demo_checkin) r CROSS JOIN demo_t t
JOIN mnt_inspection_run ru ON ru.building_id = r.building_id AND ru.run_date = t.n_end + 1
JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id AND s.name LIKE 'Kiểm tra phòng trước nhận phòng · Tòa %'
JOIN demo_room_meter m ON m.room_id = r.room_id
WHERE t.stage = 'D';

INSERT INTO mnt_inspection_result (inspection_room_id, item_id, result)
SELECT ir.id, ci.id, 'PASS'
FROM mnt_inspection_room ir JOIN mnt_inspection_run ru ON ru.id = ir.run_id
JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id AND s.name LIKE 'Kiểm tra phòng trước nhận phòng · Tòa %'
JOIN mnt_checklist_item ci ON ci.checklist_id = ru.checklist_id
WHERE ir.status = 'INSPECTED';

-- A pre-arrival Room is empty: no "people" check, only its furniture.
INSERT INTO mnt_inspection_room_check (inspection_room_id, check_key, result, condition, note)
SELECT ir.id, 'FURNITURE:' || i.item_id,
       CASE WHEN i.condition IN ('GOOD', 'WORN') THEN 'PASS' ELSE 'FAIL' END, i.condition,
       CASE i.condition WHEN 'DAMAGED' THEN 'Đã báo sửa trước khi nhận phòng.' WHEN 'WORN' THEN 'Hao mòn bình thường.' END
FROM mnt_inspection_room ir JOIN mnt_inspection_run ru ON ru.id = ir.run_id
JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id AND s.name LIKE 'Kiểm tra phòng trước nhận phòng · Tòa %'
JOIN demo_checkin_item i ON i.room_id = ir.room_id
WHERE ir.status = 'INSPECTED';

-- Each item report 1 found Damaged opened its repair, as an inspection does: still open when check-in started (the
-- repair was not done in time), assigned to the Staff member who inspected the Room (the one who finds it handles it,
-- user decision 03/12/2026); the desk of D8's Room is staffa01's
-- (D22): its Room has no student who started an inventory yet, so resolving it makes the desk Good in report 1.
INSERT INTO mnt_request (code, term_id, room_id, building_id, room_code, reporter_id, source, title, description,
                         category, location, urgency, priority, staff_may_enter, status, assignee_id, sla_due_at,
                         reported_at, furniture_item_id)
SELECT 'MR-DEMO-I' || row_number() OVER (ORDER BY ir.room_id, i.item_id), t.x_id, ir.room_id, ro.building_id, ro.code,
       ir.inspected_by, 'INSPECTION', ft.name || ' ' || f.asset_code || ' needs a repair',
       'Failed in inspection INS-' || ir.run_id || '.', 'FURNITURE', 'ROOM', 'NORMAL', 'MEDIUM', TRUE, 'ASSIGNED',
       CASE WHEN ir.room_id = (SELECT room_id FROM demo_checkin WHERE named = 8 LIMIT 1)
            THEN (SELECT id FROM demo_staff WHERE account = 'staffa01')
            ELSE ir.inspected_by END,
       t.now + interval '2 days', ir.inspected_at, i.item_id
FROM mnt_inspection_room ir JOIN mnt_inspection_run ru ON ru.id = ir.run_id
JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id AND s.name LIKE 'Kiểm tra phòng trước nhận phòng · Tòa %'
JOIN demo_checkin_item i ON i.room_id = ir.room_id AND i.condition IN ('DAMAGED', 'WORN') -- Worn opens a repair too (user decision 27/11/2026)
JOIN inv_furniture_item f ON f.id = i.item_id JOIN inv_furniture_type ft ON ft.id = f.furniture_type_id
JOIN inv_room ro ON ro.id = ir.room_id JOIN inv_building bl ON bl.id = ro.building_id
CROSS JOIN demo_t t
WHERE ir.status = 'INSPECTED' AND t.stage = 'D';

UPDATE mnt_inspection_room_check c SET created_request_id = r.id
FROM mnt_request r JOIN mnt_inspection_room ir ON ir.room_id = r.room_id
WHERE r.code LIKE 'MR-DEMO-I%' AND c.inspection_room_id = ir.id
  AND c.check_key = 'FURNITURE:' || r.furniture_item_id
  AND ir.run_id IN (SELECT ru.id FROM mnt_inspection_run ru JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id
                    WHERE s.name LIKE 'Kiểm tra phòng trước nhận phòng · Tòa %');

INSERT INTO mnt_request_event (request_id, actor_id, actor_role, text, internal, at)
SELECT r.id, r.reporter_id, 'STAFF', 'Created from inspection INS-' || ir.run_id, FALSE, r.reported_at
FROM mnt_request r JOIN mnt_inspection_room_check c ON c.created_request_id = r.id
JOIN mnt_inspection_room ir ON ir.id = c.inspection_room_id
WHERE r.code LIKE 'MR-DEMO-I%';

INSERT INTO mnt_request_event (request_id, actor_id, actor_role, text, internal, at)
SELECT r.id, NULL, NULL, 'Assigned to ' || u.display_name || ' (inspection)', FALSE, r.reported_at + interval '5 minutes'
FROM mnt_request r JOIN auth_user u ON u.id = r.assignee_id
WHERE r.code LIKE 'MR-DEMO-I%';

UPDATE mnt_request SET code = 'MR-' || lpad(id::text, greatest(6, length(id::text)), '0') WHERE code LIKE 'MR-DEMO-I%';

-- What report 1 recorded on each item reaches the furniture records, as the live events do (FurnitureDamaged, then
-- FurnitureRepairLogged "Reported"): Worn keeps the item In use as Worn; Damaged makes it Broken, with its history
-- (status changed by the inspection, repair reported). Resolving the repair turns it In use and Good again.
UPDATE inv_furniture_item f
SET condition = c.condition, status = CASE WHEN c.condition IN ('DAMAGED', 'MISSING') THEN 'BROKEN' ELSE f.status END,
    updated_at = ir.inspected_at, version = f.version + 1
FROM mnt_inspection_room_check c JOIN mnt_inspection_room ir ON ir.id = c.inspection_room_id
JOIN mnt_inspection_run ru ON ru.id = ir.run_id
JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id AND s.name LIKE 'Kiểm tra phòng trước nhận phòng · Tòa %'
CROSS JOIN demo_t t
WHERE t.stage = 'D' AND f.id = substring(c.check_key FROM 11)::bigint AND c.check_key LIKE 'FURNITURE:%'
  AND c.condition IN ('WORN', 'DAMAGED', 'MISSING');

INSERT INTO inv_furniture_event (item_id, kind, from_value, to_value, reason, by_user, at)
SELECT substring(c.check_key FROM 11)::bigint, 'STATUS', 'In use', 'Broken',
       left('Inspection INS-' || ir.run_id || coalesce(': ' || c.note, ''), 500), ir.inspected_by, ir.inspected_at
FROM mnt_inspection_room_check c JOIN mnt_inspection_room ir ON ir.id = c.inspection_room_id
JOIN mnt_inspection_run ru ON ru.id = ir.run_id
JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id AND s.name LIKE 'Kiểm tra phòng trước nhận phòng · Tòa %'
CROSS JOIN demo_t t
WHERE t.stage = 'D' AND c.check_key LIKE 'FURNITURE:%' AND c.condition IN ('DAMAGED', 'MISSING');

INSERT INTO inv_furniture_event (item_id, kind, from_value, to_value, reason, by_user, at)
SELECT r.furniture_item_id, 'REPAIR', r.code, 'Reported', left(r.title, 500), r.reporter_id,
       r.reported_at + interval '1 second'
FROM mnt_request r JOIN mnt_inspection_room_check c ON c.created_request_id = r.id
WHERE r.source = 'INSPECTION' AND r.furniture_item_id IS NOT NULL;

-- Complete one maintenance repair on a Block A FINAL check-in handover so Staff/Students can immediately view a
-- repaired item ("Nguyên vẹn · Đã bảo trì" + timestamp) in the 5th column of Report 3 (Final) right after Reset Stage D,
-- while other FINAL/SUBMITTED handovers keep open MR-xxxxxx repairs for live testing.
WITH sample_final_repair AS (
    SELECT r.id AS req_id, r.code AS req_code, r.furniture_item_id, r.assignee_id, ho. allocation_id,
           al.student_id, coalesce(ho.finalized_at, t.now - interval '4 hours') AS base_at
    FROM mnt_request r
    JOIN inv_building b ON b.id = r.building_id AND b.code = 'A'
    JOIN asg_handover_item hi ON hi.furniture_item_id = r.furniture_item_id
    JOIN asg_handover ho ON ho.id = hi.handover_id AND ho.status = 'FINAL'
    JOIN asg_allocation al ON al.id = ho.allocation_id
    CROSS JOIN demo_t t
    WHERE t.stage = 'D' AND r.status = 'ASSIGNED' AND r.furniture_item_id IS NOT NULL
    ORDER BY ho.id LIMIT 1
)
UPDATE mnt_request r
SET status = 'CLOSED',
    resolved_at = s.base_at + interval '1 hour',
    closed_at = s.base_at + interval '2 hours',
    confirmed_fixed = TRUE
FROM sample_final_repair s
WHERE r.id = s.req_id;

UPDATE inv_furniture_item f
SET condition = 'GOOD', status = 'IN_USE', updated_at = coalesce(r.closed_at, {{now}}), version = f.version + 1
FROM mnt_request r
WHERE r.furniture_item_id = f.id AND r.status = 'CLOSED' AND f.condition <> 'GOOD';

-- ---------- check-in week (D): report 1 still being made (for the demo) ----------
-- A second pre-arrival run of Block A, given to staffa02 today: five empty Rooms are prepared for the students placed
-- next (Round 2, late arrivals). Two are inspected (every item Good, meters read); three are left for Staff to inspect
-- during the demo (each item and the meters), then the run is sent; each saved Room shows in Final reports › Report 1
-- and in Rooms and beds, and the Manager follows the run's progress (Inspection schedule).
INSERT INTO mnt_inspection_schedule (building_id, name, checklist_family, scope, repeat, assignee_id, due_within_days,
                                     create_requests, notify_residents, next_run_at, status, created_at, kind)
SELECT b.id, 'Kiểm tra phòng trống trước khi xếp thêm · Tòa A', 'DEMO_TURNOVER', 'INCOMING', 'ONCE',
       (SELECT id FROM demo_staff WHERE account = 'staffa02'), 2, TRUE, FALSE, NULL, 'ACTIVE',
       t.now - interval '3 hours', 'PRE_ARRIVAL'
FROM inv_building b CROSS JOIN demo_t t WHERE b.code = 'A' AND t.stage = 'D';

INSERT INTO mnt_inspection_run (schedule_id, building_id, checklist_id, run_date, due_at, inspector_id, status,
                                created_at)
SELECT s.id, s.building_id, c.id, t.today, ((t.today + 2) + TIME '17:00') AT TIME ZONE 'Asia/Ho_Chi_Minh',
       s.assignee_id, 'IN_PROGRESS', t.now - interval '3 hours'
FROM mnt_inspection_schedule s CROSS JOIN demo_t t
JOIN mnt_checklist c ON c.family_key = 'DEMO_TURNOVER' AND c.status = 'PUBLISHED'
WHERE t.stage = 'D' AND s.name = 'Kiểm tra phòng trống trước khi xếp thêm · Tòa A';

INSERT INTO mnt_inspection_room (run_id, room_id, status, inspected_at, electricity, water, inspected_by)
SELECT ru.id, x.room_id, CASE WHEN x.n <= 2 THEN 'INSPECTED' ELSE 'PENDING' END,
       CASE WHEN x.n <= 2 THEN t.now - interval '2 hours' + interval '25 minutes' * x.n END,
       CASE WHEN x.n <= 2 THEN m.e END, CASE WHEN x.n <= 2 THEN m.w END,
       CASE WHEN x.n <= 2 THEN ru.inspector_id END
FROM mnt_inspection_run ru JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id
CROSS JOIN demo_t t
CROSS JOIN LATERAL (
    SELECT r.id AS room_id, row_number() OVER (ORDER BY r.code) AS n
    FROM inv_room r JOIN inv_building b ON b.id = r.building_id
    WHERE b.code = 'A' AND r.status = 'IN_SERVICE' AND r.code NOT IN ('A-509', 'A-803')
      AND NOT EXISTS (SELECT 1 FROM inv_bed bd JOIN asg_allocation a ON a.bed_id = bd.id
                      WHERE bd.room_id = r.id AND a.status = 'ACTIVE')
      AND NOT EXISTS (SELECT 1 FROM demo_checkin c WHERE c.room_id = r.id)
      AND EXISTS (SELECT 1 FROM inv_furniture_item f WHERE f.room_id = r.id AND f.status <> 'DISPOSED')
    ORDER BY r.code LIMIT 5) x
JOIN demo_room_meter m ON m.room_id = x.room_id
WHERE s.name = 'Kiểm tra phòng trống trước khi xếp thêm · Tòa A';

INSERT INTO mnt_inspection_room_check (inspection_room_id, check_key, result, condition)
SELECT ir.id, 'FURNITURE:' || f.id, 'PASS', 'GOOD'
FROM mnt_inspection_room ir JOIN mnt_inspection_run ru ON ru.id = ir.run_id
JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id AND s.name = 'Kiểm tra phòng trống trước khi xếp thêm · Tòa A'
JOIN inv_furniture_item f ON f.room_id = ir.room_id AND f.status <> 'DISPOSED'
WHERE ir.status = 'INSPECTED';

-- Seed 2 empty-room maintenance cases on "Kiểm tra phòng trống trước khi xếp thêm · Tòa A" for the Stage D defense demo:
--   1) 1st inspected empty room: 1 item already repaired (RESOLVED in empty room -> shows "Nguyên vẹn + Đã bảo trì" on the inspection report).
--   2) 2nd inspected empty room: 1 item Damaged with an open ASSIGNED request to staffa02 -> ready to click "Đánh dấu đã xử lý" live!
WITH empty_inspected AS (
    SELECT ir.id AS ir_id, ir.room_id, ir.run_id, ir.inspected_at, ir.inspected_by, ro.building_id, ro.code AS room_code,
           row_number() OVER (ORDER BY ro.code) AS rn
    FROM mnt_inspection_room ir
    JOIN mnt_inspection_run ru ON ru.id = ir.run_id
    JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id AND s.name = 'Kiểm tra phòng trống trước khi xếp thêm · Tòa A'
    JOIN inv_room ro ON ro.id = ir.room_id
    WHERE ir.status = 'INSPECTED'
),
picked_items AS (
    SELECT ei.*, f.id AS item_id, f.asset_code, ft.name AS type_name
    FROM empty_inspected ei
    JOIN LATERAL (
        SELECT f2.id, f2.asset_code, f2.furniture_type_id
        FROM inv_furniture_item f2
        WHERE f2.room_id = ei.room_id AND f2.status <> 'DISPOSED'
        ORDER BY f2.id LIMIT 1
    ) f ON TRUE
    JOIN inv_furniture_type ft ON ft.id = f.furniture_type_id
    WHERE ei.rn IN (1, 2)
),
ins_reqs AS (
    INSERT INTO mnt_request (code, term_id, room_id, building_id, room_code, reporter_id, source, title, description,
                             category, location, urgency, priority, staff_may_enter, status, assignee_id, sla_due_at,
                             reported_at, resolved_at, furniture_item_id)
    SELECT 'MR-DEMO-EMP' || p.rn, t.x_id, p.room_id, p.building_id, p.room_code, p.inspected_by, 'INSPECTION',
           p.type_name || ' ' || p.asset_code || ' needs a repair',
           'Failed in empty-room inspection INS-' || p.run_id || '.', 'FURNITURE', 'ROOM', 'NORMAL', 'MEDIUM', TRUE,
           CASE WHEN p.rn = 1 THEN 'RESOLVED' ELSE 'ASSIGNED' END,
           p.inspected_by, t.now + interval '2 days', p.inspected_at,
           CASE WHEN p.rn = 1 THEN t.now - interval '35 minutes' END,
           p.item_id
    FROM picked_items p CROSS JOIN demo_t t
    WHERE t.stage = 'D'
    RETURNING id, room_id, furniture_item_id, status
)
UPDATE mnt_inspection_room_check c
SET created_request_id = r.id,
    condition = CASE WHEN r.status = 'RESOLVED' THEN 'GOOD' ELSE 'DAMAGED' END,
    result = CASE WHEN r.status = 'RESOLVED' THEN 'PASS' ELSE 'FAIL' END,
    note = CASE WHEN r.status = 'RESOLVED'
                THEN 'Repaired: MR-' || lpad(r.id::text, greatest(6, length(r.id::text)), '0')
                ELSE 'Cần sửa chữa trước khi xếp sinh viên mới.' END
FROM ins_reqs r
JOIN mnt_inspection_room ir ON ir.room_id = r.room_id
JOIN mnt_inspection_run ru ON ru.id = ir.run_id
JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id AND s.name = 'Kiểm tra phòng trống trước khi xếp thêm · Tòa A'
WHERE c.inspection_room_id = ir.id AND c.check_key = 'FURNITURE:' || r.furniture_item_id;

UPDATE mnt_request
SET code = 'MR-' || lpad(id::text, greatest(6, length(id::text)), '0')
WHERE code LIKE 'MR-DEMO-EMP%';

-- A third pre-arrival (Report 1) schedule & run of Block A assigned to staffa02 (Võ Thanh Tùng) for the defense demo:
-- 8 Rooms in total (3 already inspected so they appear in Final reports › Report 1, and 5 PENDING / Cần làm so Staff
-- can live-demo inspecting a Room, recording furniture conditions + meters, and generating maintenance requests).
INSERT INTO mnt_inspection_schedule (building_id, name, checklist_family, scope, repeat, assignee_id, due_within_days,
                                     create_requests, notify_residents, next_run_at, status, created_at, kind)
SELECT b.id, 'Kiểm tra phòng trước nhận phòng (Đợt bổ sung) · Tòa A', 'DEMO_TURNOVER', 'INCOMING', 'ONCE',
       (SELECT id FROM demo_staff WHERE account = 'staffa02'), 3, TRUE, FALSE, NULL, 'ACTIVE',
       t.now - interval '2 hours', 'PRE_ARRIVAL'
FROM inv_building b CROSS JOIN demo_t t WHERE b.code = 'A' AND t.stage = 'D';

INSERT INTO mnt_inspection_run (schedule_id, building_id, checklist_id, run_date, due_at, inspector_id, status,
                                created_at)
SELECT s.id, s.building_id, c.id, t.today, ((t.today + 3) + TIME '17:00') AT TIME ZONE 'Asia/Ho_Chi_Minh',
       s.assignee_id, 'IN_PROGRESS', t.now - interval '2 hours'
FROM mnt_inspection_schedule s CROSS JOIN demo_t t
JOIN mnt_checklist c ON c.family_key = 'DEMO_TURNOVER' AND c.status = 'PUBLISHED'
WHERE t.stage = 'D' AND s.name = 'Kiểm tra phòng trước nhận phòng (Đợt bổ sung) · Tòa A';

INSERT INTO mnt_inspection_room (run_id, room_id, status, inspected_at, electricity, water, inspected_by)
SELECT ru.id, x.room_id, CASE WHEN x.n <= 3 THEN 'INSPECTED' ELSE 'PENDING' END,
       CASE WHEN x.n <= 3 THEN t.now - interval '90 minutes' + interval '20 minutes' * x.n END,
       CASE WHEN x.n <= 3 THEN m.e END, CASE WHEN x.n <= 3 THEN m.w END,
       CASE WHEN x.n <= 3 THEN ru.inspector_id END
FROM mnt_inspection_run ru JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id
CROSS JOIN demo_t t
CROSS JOIN LATERAL (
    SELECT r.id AS room_id, row_number() OVER (ORDER BY r.code) AS n
    FROM inv_room r JOIN inv_building b ON b.id = r.building_id
    WHERE b.code = 'A' AND r.status = 'IN_SERVICE' AND r.code NOT IN ('A-509', 'A-803')
      AND NOT EXISTS (SELECT 1 FROM inv_bed bd JOIN asg_allocation a ON a.bed_id = bd.id
                      WHERE bd.room_id = r.id AND a.status = 'ACTIVE')
      AND NOT EXISTS (SELECT 1 FROM demo_checkin c WHERE c.room_id = r.id)
      AND EXISTS (SELECT 1 FROM inv_furniture_item f WHERE f.room_id = r.id AND f.status <> 'DISPOSED')
    ORDER BY r.code OFFSET 5 LIMIT 8) x
JOIN demo_room_meter m ON m.room_id = x.room_id
WHERE s.name = 'Kiểm tra phòng trước nhận phòng (Đợt bổ sung) · Tòa A';

INSERT INTO mnt_inspection_room_check (inspection_room_id, check_key, result, condition)
SELECT ir.id, 'FURNITURE:' || f.id, 'PASS', 'GOOD'
FROM mnt_inspection_room ir JOIN mnt_inspection_run ru ON ru.id = ir.run_id
JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id AND s.name = 'Kiểm tra phòng trước nhận phòng (Đợt bổ sung) · Tòa A'
JOIN inv_furniture_item f ON f.room_id = ir.room_id AND f.status <> 'DISPOSED'
WHERE ir.status = 'INSPECTED';

-- ---------- open runs of the Block's inspection Staff (every stage) ----------
-- Two weekly checks started by the Managers and assigned to staff<block>02, still in progress, so the Staff page lists
-- several runs to switch between: security and door codes (started today) and bathrooms (started yesterday). Six
-- occupied Rooms each, the first two already inspected (every item passed, furniture Good).
INSERT INTO mnt_inspection_schedule (building_id, name, checklist_family, scope, repeat, assignee_id, due_within_days,
                                     create_requests, notify_residents, next_run_at, status, created_at, kind)
SELECT b.id, v.name || ' · Tòa ' || b.code, v.family, 'OCCUPIED', 'WEEKLY',
       (SELECT id FROM demo_staff WHERE account = 'staff' || lower(b.code) || '02'), v.due, TRUE, FALSE,
       ((t.today + 7 - v.started) + TIME '07:00') AT TIME ZONE 'Asia/Ho_Chi_Minh', 'ACTIVE',
       t.now - interval '10 days', 'PERIODIC'
FROM inv_building b CROSS JOIN demo_t t
CROSS JOIN (VALUES ('Kiểm tra an ninh & khóa mã cửa', 'CL_SECURITY', 3, 0),
                   ('Kiểm tra nhà vệ sinh & nhà tắm', 'CL_BATHROOM', 4, 1)) v (name, family, due, started)
WHERE b.code BETWEEN 'A' AND 'H'
  AND EXISTS (SELECT 1 FROM demo_staff WHERE account = 'staff' || lower(b.code) || '02');

INSERT INTO mnt_inspection_run (schedule_id, building_id, checklist_id, run_date, due_at, inspector_id, status,
                                created_at)
SELECT s.id, s.building_id, c.id, t.today - v.started,
       ((t.today - v.started + s.due_within_days) + TIME '23:59') AT TIME ZONE 'Asia/Ho_Chi_Minh',
       s.assignee_id, 'IN_PROGRESS', t.now - interval '1 hour' * (1 + 24 * v.started)
FROM mnt_inspection_schedule s CROSS JOIN demo_t t
JOIN (VALUES ('Kiểm tra an ninh & khóa mã cửa', 'CL_SECURITY', 0),
             ('Kiểm tra nhà vệ sinh & nhà tắm', 'CL_BATHROOM', 1)) v (name, family, started)
  ON s.name LIKE v.name || ' · Tòa %'
JOIN mnt_checklist c ON c.family_key = v.family AND c.status = 'PUBLISHED';

INSERT INTO mnt_inspection_room (run_id, room_id, status, inspected_at, inspected_by)
SELECT x.run_id, x.room_id, CASE WHEN x.n <= 2 THEN 'INSPECTED' ELSE 'PENDING' END,
       CASE WHEN x.n <= 2 THEN t.now - interval '30 minutes' * x.n END,
       CASE WHEN x.n <= 2 THEN x.inspector_id END
FROM demo_t t CROSS JOIN LATERAL (
    SELECT ru.id AS run_id, ru.inspector_id, r.id AS room_id,
           row_number() OVER (PARTITION BY ru.id ORDER BY r.code) AS n
    FROM mnt_inspection_run ru JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id
    JOIN inv_room r ON r.building_id = ru.building_id AND r.status = 'IN_SERVICE'
    WHERE s.name LIKE 'Kiểm tra an ninh & khóa mã cửa · Tòa %' OR s.name LIKE 'Kiểm tra nhà vệ sinh & nhà tắm · Tòa %') x
WHERE x.n <= 6;

INSERT INTO mnt_inspection_result (inspection_room_id, item_id, result)
SELECT ir.id, ci.id, 'PASS'
FROM mnt_inspection_room ir JOIN mnt_inspection_run ru ON ru.id = ir.run_id
JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id
JOIN mnt_checklist_item ci ON ci.checklist_id = ru.checklist_id
WHERE ir.status = 'INSPECTED'
  AND (s.name LIKE 'Kiểm tra an ninh & khóa mã cửa · Tòa %' OR s.name LIKE 'Kiểm tra nhà vệ sinh & nhà tắm · Tòa %');

INSERT INTO mnt_inspection_room_check (inspection_room_id, check_key, result, condition)
SELECT ir.id, 'PEOPLE', 'PASS', NULL
FROM mnt_inspection_room ir JOIN mnt_inspection_run ru ON ru.id = ir.run_id
JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id
WHERE ir.status = 'INSPECTED'
  AND (s.name LIKE 'Kiểm tra an ninh & khóa mã cửa · Tòa %' OR s.name LIKE 'Kiểm tra nhà vệ sinh & nhà tắm · Tòa %')
UNION ALL
SELECT ir.id, 'FURNITURE:' || i.id, 'PASS', 'GOOD'
FROM mnt_inspection_room ir JOIN mnt_inspection_run ru ON ru.id = ir.run_id
JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id
JOIN inv_furniture_item i ON i.room_id = ir.room_id AND i.status <> 'DISPOSED'
WHERE ir.status = 'INSPECTED'
  AND (s.name LIKE 'Kiểm tra an ninh & khóa mã cửa · Tòa %' OR s.name LIKE 'Kiểm tra nhà vệ sinh & nhà tắm · Tòa %');

-- Previous week's submitted run for Block A's weekly security & bathroom schedules so each category has 2 runs (1 Sent + 1 In progress).
INSERT INTO mnt_inspection_run (schedule_id, building_id, checklist_id, run_date, due_at, inspector_id, status,
                                submitted_at, created_at)
SELECT s.id, s.building_id, c.id, t.today - 7 - v.started,
       ((t.today - 7 - v.started + s.due_within_days) + TIME '23:59') AT TIME ZONE 'Asia/Ho_Chi_Minh',
       s.assignee_id, 'SUBMITTED', t.now - interval '6 days', t.now - interval '7 days'
FROM mnt_inspection_schedule s CROSS JOIN demo_t t
JOIN inv_building b ON b.id = s.building_id AND b.code = 'A'
JOIN (VALUES ('Kiểm tra an ninh & khóa mã cửa', 'CL_SECURITY', 0),
             ('Kiểm tra nhà vệ sinh & nhà tắm', 'CL_BATHROOM', 1)) v (name, family, started)
  ON s.name = v.name || ' · Tòa A'
JOIN mnt_checklist c ON c.family_key = v.family AND c.status = 'PUBLISHED';

INSERT INTO mnt_inspection_room (run_id, room_id, status, inspected_at, inspected_by)
SELECT x.run_id, x.room_id, 'INSPECTED', t.now - interval '6 days' - interval '15 minutes' * x.n, x.inspector_id
FROM demo_t t CROSS JOIN LATERAL (
    SELECT ru.id AS run_id, ru.inspector_id, r.id AS room_id,
           row_number() OVER (PARTITION BY ru.id ORDER BY r.code) AS n
    FROM mnt_inspection_run ru JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id
    JOIN inv_room r ON r.building_id = ru.building_id AND r.status = 'IN_SERVICE'
    WHERE ru.status = 'SUBMITTED'
      AND (s.name = 'Kiểm tra an ninh & khóa mã cửa · Tòa A' OR s.name = 'Kiểm tra nhà vệ sinh & nhà tắm · Tòa A')) x
WHERE x.n BETWEEN 3 AND 6;

INSERT INTO mnt_inspection_result (inspection_room_id, item_id, result)
SELECT ir.id, ci.id, 'PASS'
FROM mnt_inspection_room ir JOIN mnt_inspection_run ru ON ru.id = ir.run_id
JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id
JOIN mnt_checklist_item ci ON ci.checklist_id = ru.checklist_id
WHERE ru.status = 'SUBMITTED'
  AND (s.name = 'Kiểm tra an ninh & khóa mã cửa · Tòa A' OR s.name = 'Kiểm tra nhà vệ sinh & nhà tắm · Tòa A');

INSERT INTO mnt_inspection_room_check (inspection_room_id, check_key, result, condition)
SELECT ir.id, 'PEOPLE', 'PASS', NULL
FROM mnt_inspection_room ir JOIN mnt_inspection_run ru ON ru.id = ir.run_id
JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id
WHERE ru.status = 'SUBMITTED'
  AND (s.name = 'Kiểm tra an ninh & khóa mã cửa · Tòa A' OR s.name = 'Kiểm tra nhà vệ sinh & nhà tắm · Tòa A')
UNION ALL
SELECT ir.id, 'FURNITURE:' || i.id, 'PASS', 'GOOD'
FROM mnt_inspection_room ir JOIN mnt_inspection_run ru ON ru.id = ir.run_id
JOIN mnt_inspection_schedule s ON s.id = ru.schedule_id
JOIN inv_furniture_item i ON i.room_id = ir.room_id AND i.status <> 'DISPOSED'
WHERE ru.status = 'SUBMITTED'
  AND (s.name = 'Kiểm tra an ninh & khóa mã cửa · Tòa A' OR s.name = 'Kiểm tra nhà vệ sinh & nhà tắm · Tòa A');

-- Every request above takes its priority from Admin › Maintenance levels, as a real one does (V166, user decision
-- 03/12/2026): its basis (category and urgency, severity, or the furniture item's condition) gives the level.
SELECT mnt_apply_priority_rules();
