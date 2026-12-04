-- A student who leaves before the end of the Term gets no part of the room fee back (user decision 04/12/2026). The
-- "Check-out before the end of the Term" rule was shown to Admins but no code ever applied it, so it goes.
DELETE FROM cfg_refund_rule r
WHERE r.trigger_code = 'EARLY_CHECK_OUT'
  AND NOT EXISTS (SELECT 1 FROM bil_refund b WHERE b.rule_id = r.id);
