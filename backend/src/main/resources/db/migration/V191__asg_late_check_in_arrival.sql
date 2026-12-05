-- =====================================================================
-- CampusStay FPT — V162: an approved late check-in holds the door code
-- until the student's arrival day (user decision 02/12/2026).
-- Before, an approved late check-in released the code on the first
-- check-in day, so a student who asked to come on 25/12 could start the
-- check-in inventory from home. Now the code and the inventory wait for the
-- day the student asked for (or the approved deadline, if earlier); Staff
-- open them earlier when the student turns up at the desk ("Student
-- arrived"), which stamps arrived_at.
-- =====================================================================

ALTER TABLE asg_late_check_in ADD COLUMN arrived_at TIMESTAMPTZ;
ALTER TABLE asg_late_check_in ADD COLUMN arrived_by BIGINT REFERENCES auth_user (id);
