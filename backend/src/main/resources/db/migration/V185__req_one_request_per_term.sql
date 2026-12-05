-- Room change and swap rules of the requests window (spec 2026-12-05 §3.2–3.3, §4, ADR-34) and the swap board removed
-- (R4). Students file between M2 and M3: one room change per Term (any status) and one swap invitation sent per Term
-- (any status). Older rows that break the new rules are demo data (spec §9 G): the newest one of each student and Term
-- is kept, the demo reset rebuilds the rest.

-- One room change per student and Term, whatever its status.
DELETE FROM req_room_change r
WHERE EXISTS (SELECT 1 FROM req_room_change n
              WHERE n.student_id = r.student_id AND n.term_id = r.term_id
                AND (n.submitted_at, n.id) > (r.submitted_at, r.id));
DROP INDEX ux_rc_one_open;
CREATE UNIQUE INDEX ux_rc_one_per_term ON req_room_change (student_id, term_id);

-- The swap board.
ALTER TABLE req_swap DROP COLUMN post_id;
DROP TABLE req_swap_post;
UPDATE req_swap SET kind = 'DIRECT' WHERE kind <> 'DIRECT';
ALTER TABLE req_swap DROP CONSTRAINT req_swap_kind_check;
ALTER TABLE req_swap ADD CONSTRAINT ck_swap_kind CHECK (kind = 'DIRECT');
DELETE FROM cfg_parameter WHERE key IN ('swap.invitation_hours', 'swap.post_days');

-- One swap invitation sent per student and Term, whatever its status: the sender is the student of the A Allocation.
ALTER TABLE req_swap ADD COLUMN a_student_id BIGINT REFERENCES auth_user (id);
UPDATE req_swap s SET a_student_id = a.student_id FROM asg_allocation a WHERE a.id = s.a_allocation_id;
ALTER TABLE req_swap ALTER COLUMN a_student_id SET NOT NULL;
DELETE FROM req_swap s
WHERE EXISTS (SELECT 1 FROM req_swap n
              WHERE n.a_student_id = s.a_student_id AND n.term_id = s.term_id
                AND (n.created_at, n.id) > (s.created_at, s.id));
CREATE UNIQUE INDEX ux_swap_one_sent_per_term ON req_swap (a_student_id, term_id);
