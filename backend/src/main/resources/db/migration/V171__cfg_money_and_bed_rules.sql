-- =====================================================================
-- CampusStay FPT — V171: parameters of the money and Bed rules R1, R3, R10
-- (plan 2026-12): how long a fee issued late can be paid, when only a
-- Manager may record a payment, how long a claim may wait, and whether two
-- Managers are needed for a refund. (V156–V170 are used by another branch.)
-- =====================================================================

INSERT INTO cfg_parameter (key, section, label, value_type, value, helper, sort_order, settings_group, used_in) VALUES
  ('renewal.fee_min_hours', 'Deadlines and reminders', 'Time to pay a next-Term fee issued late, at least (hours)',
     'INT', '72', NULL, 44, 'DEADLINES', 'Next-Term fees'),
  ('payment.rejections_to_office', 'Deadlines and reminders',
     'Rejected claims after which only a Manager records the payment (Utility, damage, room change)',
     'INT', '3', NULL, 45, 'DEADLINES', 'Payment claims'),
  ('payment.claim_decide_hours', 'Deadlines and reminders', 'Payment claims are overdue for Managers after (hours)',
     'INT', '48', NULL, 46, 'DEADLINES', 'Work waiting for Managers'),
  ('refund.separate_payer', 'Refunds, penalties and terminations',
     'The Manager who decides a refund may not record its transfer', 'BOOL', 'false', NULL, 60, 'REFUNDS',
     'Refunds marked paid')
ON CONFLICT (key) DO NOTHING;
