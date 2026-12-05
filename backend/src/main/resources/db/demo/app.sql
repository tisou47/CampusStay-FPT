-- =====================================================================
-- Demo data — Applications (APP): every resident of Term N was assigned
-- through an Application; the new students of N+1 apply, pay their
-- Deposit, are reviewed and (from stage B) assigned or Not placed in Round 1,
-- choose Round 2 or a refund and, in C, are placed in Round 2, cancelled or
-- forfeited. Prices and the Deposit come from each Term's price table.
-- =====================================================================

-- Term N: the residents' Applications (Allocated).
INSERT INTO app_application (id, code, term_id, student_id, room_type_id, room_class_id, term_price, surcharge_rate,
                             deposit_amount, status, roommate_mode, contact, consent_matching, consent_rules,
                             consented_at, deposit_due_at, submitted_at, reviewed_by, reviewed_at, created_at, updated_at,
                             student_name, student_code, gender, stay_terms)
OVERRIDING SYSTEM VALUE
WITH src AS (
    SELECT nextval(pg_get_serial_sequence('app_application', 'id')) AS id, d.*,
           t.n_reg_open + interval '1 hour' * (d.h * 3) AS created
    FROM demo_res d CROSS JOIN demo_t t)
SELECT s.id, 'APP-' || t.n_code || '-' || lpad(s.id::text, greatest(6, length(s.id::text)), '0'), t.n_id, s.student_id,
       s.room_type_id, s.room_class_id, p.price, rc.surcharge_rate,
       round(p.price * cfg.deposit_percent / 100 / 1000) * 1000, 'ALLOCATED', 'NONE',
       jsonb_build_object('phone', st.phone, 'email', NULL, 'emergencyName', st.emergency_name,
                          'relationship', st.emergency_relationship, 'emergencyPhone', st.emergency_phone),
       TRUE, TRUE, s.created, s.created + interval '48 hours', s.created + interval '2 hours',
       (SELECT id FROM demo_staff WHERE account = 'manager0' || ((ascii(s.block) - 65) % 4 + 1)), t.n_results - interval '3 days',
       s.created, t.n_results, s.name, s.code, s.gender, s.committed
FROM src s CROSS JOIN demo_t t CROSS JOIN cfg_term cfg
JOIN cfg_term_price p ON p.term_id = cfg.id AND p.room_type_id = s.room_type_id AND p.room_class_id = s.room_class_id
JOIN cfg_room_class rc ON rc.id = s.room_class_id
JOIN auth_student st ON st.user_id = s.student_id
WHERE cfg.id = t.n_id;

-- Term N: the check-in inventory students (S40–S45) were given their place by a Manager after the assignment.
INSERT INTO app_application (id, code, term_id, student_id, room_type_id, room_class_id, term_price, surcharge_rate,
                             deposit_amount, status, roommate_mode, contact, consent_matching, consent_rules,
                             consented_at, deposit_due_at, submitted_at, reviewed_by, reviewed_at, created_at, updated_at,
                             student_name, student_code, gender, stay_terms)
OVERRIDING SYSTEM VALUE
WITH src AS (
    SELECT nextval(pg_get_serial_sequence('app_application', 'id')) AS id, h.student_id, r.room_type_id,
           r.room_class_id, t.now - interval '25 days' AS created
    FROM demo_handover h CROSS JOIN demo_t t JOIN inv_room r ON r.id = h.room_id)
SELECT s.id, 'APP-' || t.n_code || '-' || lpad(s.id::text, greatest(6, length(s.id::text)), '0'), t.n_id, s.student_id,
       s.room_type_id, s.room_class_id, p.price, rc.surcharge_rate,
       round(p.price * cfg.deposit_percent / 100 / 1000) * 1000, 'ALLOCATED', 'NONE',
       jsonb_build_object('phone', st.phone, 'email', NULL, 'emergencyName', st.emergency_name,
                          'relationship', st.emergency_relationship, 'emergencyPhone', st.emergency_phone),
       TRUE, TRUE, s.created, s.created + interval '48 hours', s.created + interval '2 hours',
       (SELECT id FROM demo_staff WHERE account = 'manager01'), s.created + interval '1 day',
       s.created, s.created + interval '1 day', u.display_name, st.student_code, st.gender, 1
FROM src s CROSS JOIN demo_t t CROSS JOIN cfg_term cfg
JOIN cfg_term_price p ON p.term_id = cfg.id AND p.room_type_id = s.room_type_id AND p.room_class_id = s.room_class_id
JOIN cfg_room_class rc ON rc.id = s.room_class_id
JOIN auth_student st ON st.user_id = s.student_id
JOIN auth_user u ON u.id = s.student_id
WHERE cfg.id = t.n_id;

-- Term N+1: the new students. Awaiting Deposit ones applied in the last day (S05 a little earlier: its first claim
-- was rejected).
INSERT INTO app_application (id, code, term_id, student_id, room_type_id, room_class_id, term_price, surcharge_rate,
                             deposit_amount, status, roommate_mode, contact, consent_matching, consent_rules,
                             consented_at, deposit_due_at, submitted_at, reviewed_by, reviewed_at, created_at, updated_at,
                             student_name, student_code, gender, stay_terms, round)
OVERRIDING SYSTEM VALUE
WITH src AS (
    SELECT nextval(pg_get_serial_sequence('app_application', 'id')) AS id, a.*,
           CASE WHEN a.status = 'AWAITING_DEPOSIT' AND a.scenario = 'S05' THEN t.now - interval '30 hours'
                WHEN a.status = 'AWAITING_DEPOSIT' THEN t.now - interval '1 hour' * (2 + a.h % 18)
                -- new in Round 2: applied once Round-2 registration opened
                WHEN a.round = 2 AND NOT a.left_out
                    THEN least(t.x_results + interval '1 hour' * (2 + a.h % 30), t.now - interval '6 hours')
                ELSE least(t.x_reg_open + interval '1 hour' * (a.h * 2 + 1), t.now - interval '2 days') END AS created
    FROM demo_app a CROSS JOIN demo_t t)
SELECT s.id, 'APP-' || t.x_code || '-' || lpad(s.id::text, greatest(6, length(s.id::text)), '0'), t.x_id, s.student_id,
       s.room_type_id, s.room_class_id, p.price, rc.surcharge_rate,
       round(p.price * cfg.deposit_percent / 100 / 1000) * 1000, s.status, 'NONE',
       jsonb_build_object('phone', st.phone, 'email', NULL, 'emergencyName', st.emergency_name,
                          'relationship', st.emergency_relationship, 'emergencyPhone', st.emergency_phone),
       TRUE, TRUE, s.created, s.created + interval '48 hours',
       CASE WHEN s.status <> 'AWAITING_DEPOSIT' THEN s.created + interval '3 hours' END,
       CASE WHEN s.status IN ('APPROVED', 'ALLOCATED', 'NOT_PLACED', 'FORFEITED') OR s.left_out
            THEN (SELECT id FROM demo_staff WHERE account = 'manager01') END,
       CASE WHEN s.status IN ('APPROVED', 'ALLOCATED', 'NOT_PLACED', 'FORFEITED') OR s.left_out
            THEN least(s.created + interval '1 day', t.now - interval '1 hour') END,
       s.created, s.created + interval '3 hours', s.name, s.code, s.gender, 1 + s.h % 2, s.round
FROM src s CROSS JOIN demo_t t CROSS JOIN cfg_term cfg
JOIN cfg_term_price p ON p.term_id = cfg.id AND p.room_type_id = s.room_type_id AND p.room_class_id = s.room_class_id
JOIN cfg_room_class rc ON rc.id = s.room_class_id
JOIN auth_student st ON st.user_id = s.student_id
WHERE cfg.id = t.x_id;

-- Their history, as the student's Application page shows it.
INSERT INTO app_application_event (application_id, status, text, actor_id, at)
SELECT a.id, 'AWAITING_DEPOSIT', 'Application created; the Deposit is due within 48 hours', a.student_id, a.created_at
FROM app_application a;

INSERT INTO app_application_event (application_id, status, text, actor_id, at)
SELECT a.id, 'SUBMITTED', 'Deposit paid; the Application is submitted', a.student_id, a.submitted_at
FROM app_application a WHERE a.submitted_at IS NOT NULL;

INSERT INTO app_application_event (application_id, status, text, actor_id, at)
SELECT a.id, 'APPROVED', 'Application approved', a.reviewed_by, a.reviewed_at
FROM app_application a WHERE a.reviewed_at IS NOT NULL;

-- Round 1's publication left them without a Room, with the engine's reason (AssignmentEngine NO_GROUP, NO_ROOM).
INSERT INTO app_application_event (application_id, status, text, note, at)
SELECT ap.id, 'NOT_PLACED', 'Not placed',
       CASE WHEN d.h % 2 = 0 THEN 'Not enough students chose this kind of Room to fill one.'
            ELSE 'No empty Room of this kind is left.' END, t.x_results
FROM demo_app d CROSS JOIN demo_t t JOIN app_application ap ON ap.term_id = t.x_id AND ap.student_id = d.student_id
WHERE d.left_out;

-- Their choice: Round 2 (the Deposit carries over), the refund (S34's SE220013 in C), or none before Round-2
-- registration closed.
INSERT INTO app_application_event (application_id, status, text, actor_id, at)
SELECT ap.id, 'APPROVED', 'Moved to Round 2', d.student_id, least(t.x_results + interval '1 hour' * (3 + d.h % 20), t.now - interval '1 hour')
FROM demo_app d CROSS JOIN demo_t t JOIN app_application ap ON ap.term_id = t.x_id AND ap.student_id = d.student_id
WHERE d.left_out AND d.round = 2;

INSERT INTO app_application_event (application_id, status, text, note, actor_id, at)
SELECT ap.id, 'CANCELLED',
       CASE WHEN d.code = 'SE220013' THEN 'Refund chosen instead of Round 2'
            ELSE 'No choice made before Round 2 registration closed' END,
       'The Application is cancelled; the Deposit is refunded after a Manager approves.',
       CASE WHEN d.code = 'SE220013' THEN d.student_id END,
       CASE WHEN d.code = 'SE220013' THEN t.x_results + interval '1 day' ELSE t.x_r2_close + interval '5 minutes' END
FROM demo_app d CROSS JOIN demo_t t JOIN app_application ap ON ap.term_id = t.x_id AND ap.student_id = d.student_id
WHERE d.status = 'CANCELLED';

INSERT INTO app_application_event (application_id, status, text, at)
SELECT a.id, 'FORFEITED', 'The Balance was not paid by its deadline: the Bed was released and the Deposit kept',
       t.x_balance_due + interval '10 minutes'
FROM app_application a CROSS JOIN demo_t t WHERE a.status = 'FORFEITED';
