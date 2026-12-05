-- A student cancels an Application only while registration of its round is open, and a paid Deposit is not refunded
-- (user decision 05/12/2026: applying and cancelling must not be a way to move money around). Students the dormitory
-- leaves without a Bed keep their 100 % rules (Not placed, Round 2 with no Bed, rejection).
INSERT INTO cfg_refund_rule (trigger_code, description, refund_percent, approver_role, sort_order)
SELECT 'CANCEL_BY_STUDENT', 'Application cancelled by the student while registration is open', 0, 'SYSTEM', 1
WHERE NOT EXISTS (SELECT 1 FROM cfg_refund_rule WHERE trigger_code = 'CANCEL_BY_STUDENT');

-- "After results" no longer happens: an Application cannot be cancelled once its round's registration closed.
DELETE FROM cfg_refund_rule r
WHERE r.trigger_code = 'CANCEL_AFTER_RESULTS'
  AND NOT EXISTS (SELECT 1 FROM bil_refund b WHERE b.rule_id = r.id);

-- The deadline is the round's registration close for every Term: the choice is gone.
DELETE FROM cfg_parameter WHERE key = 'application.cancel_until';
