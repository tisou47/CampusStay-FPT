-- =====================================================================
-- Demo data — Requests (REQ): the next-Term requests of the scenarios,
-- open in stage A (decided from M3 until M4) and decided from stage B: room
-- changes in the same Block (S12, approved: moves to A-606) and to another
-- Block (S13: cancelled by the student in stage A, rejected from stage B)
-- and a swap pair (S14, approved from stage B: they exchange Beds).
-- =====================================================================

INSERT INTO req_room_change (code, term_id, student_id, allocation_id, building_id, kind, target_room_type_id,
                             target_room_class_id, reason_code, details, status, sla_due_at, target_bed_id, decided_by,
                             decided_at, decision_reason, decision_note, submitted_at)
SELECT 'RC-DEMO-' || v.scenario, t.x_id, d.student_id, x.id, d.building_id, v.kind, d.room_type_id,
       d.room_class_id,
       v.reason, v.details,
       CASE WHEN t.stage = 'A' AND v.scenario = 'S13' THEN 'CANCELLED' WHEN t.stage = 'A' THEN 'SUBMITTED'
            WHEN v.scenario = 'S12' THEN 'APPROVED' ELSE 'REJECTED' END, t.x_m4,
       CASE WHEN t.stage <> 'A' AND v.scenario = 'S12'
            THEN (SELECT b.id FROM inv_bed b JOIN inv_room r ON r.id = b.room_id WHERE r.code = 'A-606' AND b.label = 'A') END,
       CASE WHEN t.stage <> 'A' THEN (SELECT id FROM demo_staff WHERE account = 'staffa01') END,
       CASE WHEN t.stage <> 'A' THEN t.x_m3 + interval '1 day' END,
       CASE WHEN t.stage <> 'A' AND v.scenario = 'S13' THEN 'NO_MATCHING_BED' END,
       CASE WHEN t.stage <> 'A' AND v.scenario = 'S12' THEN 'Moves to A-606 Bed A next Term.'
            WHEN t.stage <> 'A' THEN 'No Bed of your Room Type and Class is free in Block B next Term.'
            ELSE CASE WHEN v.scenario = 'S13' THEN 'Cancelled by you.' END END,
       t.x_m2 + interval '1 day' + interval '3 hours'
FROM (VALUES ('S12', 'SAME', 'ROOMMATE_CONFLICT', 'We study at different hours; I would like a quieter Room on this floor.'),
             ('S13', 'SAME', 'OTHER', 'I would like a Room in Block B next Term, closer to the canteen.')) v
     (scenario, kind, reason, details)
JOIN demo_res d ON d.scenario = v.scenario CROSS JOIN demo_t t
JOIN asg_allocation x ON x.term_id = t.x_id AND x.student_id = d.student_id AND x.bed_id = d.bed_id;

UPDATE req_room_change r SET code = 'RC-' || t.x_code || '-' || lpad(r.id::text, greatest(6, length(r.id::text)), '0')
FROM demo_t t WHERE r.code LIKE 'RC-DEMO-%';

INSERT INTO req_swap (term_id, kind, a_student_id, a_allocation_id, b_allocation_id, status, cross_block, reason, expires_at,
                      agreed_at, created_at, a_building_id, b_building_id, decided_by, decided_at)
SELECT t.x_id, 'DIRECT', da.student_id, xa.id, xb.id, CASE WHEN t.stage = 'A' THEN 'PENDING' ELSE 'APPROVED' END, FALSE,
       'We are friends from the same class and would like to share a floor.', t.x_m3, t.x_m2 + interval '2 days 2 hours',
       t.x_m2 + interval '2 days', da.building_id, db.building_id,
       CASE WHEN t.stage <> 'A' THEN (SELECT id FROM demo_staff WHERE account = 'staffa01') END,
       CASE WHEN t.stage <> 'A' THEN t.x_m3 + interval '1 day 2 hours' END
FROM demo_res da JOIN demo_res db ON db.code = 'SE210013' CROSS JOIN demo_t t
JOIN asg_allocation xa ON xa.term_id = t.x_id AND xa.student_id = da.student_id AND xa.bed_id = da.bed_id
JOIN asg_allocation xb ON xb.term_id = t.x_id AND xb.student_id = db.student_id AND xb.bed_id = db.bed_id
WHERE da.code = 'SE210012';

