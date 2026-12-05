-- Staff and Managers no longer move residents (spec 2026-12-05 R1, ADR-34): the operational-move log and its
-- notification go. Room changes, swaps and an escalation's temporary move stay.
DROP TABLE asg_move;
DELETE FROM ntf_template WHERE key = 'RESIDENT_MOVED';
