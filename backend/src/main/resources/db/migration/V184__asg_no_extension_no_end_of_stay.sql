-- Extension, the student's end of stay and the stay length are removed (spec 2026-12-05 R2 + R3, ADR-34). A resident
-- keeps the Bed at M2 and stays by paying the next-Term fee; without payment by M7 the Bed is released. Old end
-- reasons NOT_EXTENDED and END_OF_STAY stay valid for history.

-- Every next-Term Allocation continues: nothing awaits an extension any more.
UPDATE asg_allocation SET renewal = 'CONTINUING' WHERE renewal = 'AWAITING_EXTENSION';
ALTER TABLE asg_allocation DROP CONSTRAINT asg_allocation_renewal_check;
ALTER TABLE asg_allocation ADD CONSTRAINT ck_alloc_renewal CHECK (renewal = 'CONTINUING');

-- The Stay no longer commits to a number of Terms.
DROP VIEW rpt_v_stay;
ALTER TABLE asg_stay DROP COLUMN committed_terms;
CREATE VIEW rpt_v_stay AS
SELECT id, student_id, first_term_id, last_term_id, terms_used, status, end_kind, started_at, ended_at
FROM asg_stay;

DROP VIEW rpt_v_renewal;
ALTER TABLE asg_renewal DROP COLUMN awaiting;
CREATE VIEW rpt_v_renewal AS
SELECT term_id, previous_term_id, opened_at, continuing, closed_at, fees_issued_at, fees_closed_at
FROM asg_renewal;

-- Extension and end-of-stay requests.
DROP VIEW rpt_v_stay_request;
DROP TABLE req_stay_request;

-- The Application's stay length.
DROP VIEW rpt_v_application;
ALTER TABLE app_application DROP COLUMN stay_terms;
CREATE VIEW rpt_v_application AS
SELECT id, code, term_id, student_id, student_name, student_code, gender, room_type_id, room_class_id, status,
       created_at, submitted_at, deposit_due_at
FROM app_application;

DELETE FROM cfg_parameter WHERE key IN ('stay.max_terms', 'stay.program_semesters', 'stay.auto_extension');

-- Notifications.
DELETE FROM ntf_template WHERE key IN ('STAY_LAST_TERM', 'END_OF_STAY_NOTICE');
DELETE FROM ntf_email_template t WHERE t.key = 'END_OF_STAY_NOTICE'
  AND NOT EXISTS (SELECT 1 FROM ntf_email_campaign c WHERE c.template_key = t.key);
UPDATE ntf_template
SET body = 'Your Bed is kept for {{term}}. Ask for a room change or a swap before {{closesAt}}. Pay the next-Term fee when it is issued to keep it.',
    body_vi = 'Giường của bạn được giữ cho {{term}}. Hãy gửi yêu cầu đổi phòng hoặc đổi chéo trước {{closesAt}}. Thanh toán phí kỳ sau khi được phát hành để giữ giường.',
    variables = '{room,term,closesAt}'
WHERE key = 'REQUESTS_WINDOW_OPEN';
UPDATE ntf_template SET event = 'A next-Term Allocation was cancelled (fee not paid, not enrolled, terminated)'
WHERE key = 'NEXT_TERM_CANCELLED';
