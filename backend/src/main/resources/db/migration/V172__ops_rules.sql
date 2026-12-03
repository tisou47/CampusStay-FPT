-- =====================================================================
-- CampusStay FPT — V172: operations rules R13, R14, R17 (plan 2026-12):
-- the run an inspection follows up, the first reminder of Family Day
-- guests past their time slot, and the hours a time slot may span.
-- =====================================================================

ALTER TABLE mnt_inspection_run ADD COLUMN follow_up_of BIGINT REFERENCES mnt_inspection_run (id);

INSERT INTO cfg_parameter (key, section, label, value_type, value, helper, sort_order, settings_group, used_in) VALUES
  ('family_day.overdue_remind_minutes', 'Deadlines and reminders',
     'Minutes after a Family Day time slot when students are reminded of guests still inside', 'INT', '15', NULL, 62,
     'DEADLINES', 'Family Day: guests past their time slot'),
  ('family_day.open_hour', 'Deadlines and reminders', 'Earliest hour of a Family Day time slot', 'INT', '6', NULL, 63,
     'DEADLINES', 'Family Day: time slots'),
  ('family_day.close_hour', 'Deadlines and reminders', 'Latest hour of a Family Day time slot', 'INT', '22', NULL, 64,
     'DEADLINES', 'Family Day: time slots')
ON CONFLICT (key) DO NOTHING;
