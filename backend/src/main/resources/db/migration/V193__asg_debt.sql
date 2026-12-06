-- =====================================================================
-- CampusStay FPT — V193: debt before the next-Term fees (spec
-- 2026-12-06-self-service-check-out-design.md R10). Debts are paid by one
-- date for everyone (the next-Term fee deadline minus some months); Managers
-- see debtors some days before it, remind them, and may end the next-Term
-- stay of one who still owes after it (end reason DEBT).
-- =====================================================================
ALTER TABLE asg_allocation DROP CONSTRAINT ck_alloc_end_reason;
ALTER TABLE asg_allocation ADD CONSTRAINT ck_alloc_end_reason CHECK (end_reason IN ('CHECK_OUT', 'ROOM_CHANGE',
    'SWAP', 'CANCELLED', 'TERM_END', 'FORFEIT', 'END_OF_STAY', 'NOT_EXTENDED', 'FEE_NOT_PAID', 'NOT_ENROLLED',
    'TERMINATED', 'MOVE', 'TEMPORARY', 'NO_CHECK_OUT', 'DEBT'));

INSERT INTO cfg_parameter (key, section, label, value_type, value, helper, sort_order, settings_group, used_in) VALUES
  ('debt.pay_by_months', 'Deadlines and reminders', 'Debts are paid by the next-Term fee deadline minus (months)',
     'INT', '1', NULL, 47, 'DEADLINES', 'Next-Term fees'),
  ('debt.mark_days', 'Deadlines and reminders', 'Managers see debtors from this many days before that date',
     'INT', '14', NULL, 48, 'DEADLINES', 'Next-Term fees')
ON CONFLICT (key) DO NOTHING;

INSERT INTO ntf_template (key, event, push, title_en, title_vi, body, body_vi, variables) VALUES
  ('DEBT_REMINDER', 'A Manager reminded a continuing resident of an overdue Invoice before the next-Term fees', TRUE,
     'Pay your overdue Invoice by {{payBy}}', 'Hãy thanh toán hóa đơn quá hạn trước {{payBy}}',
     'You still owe an overdue Invoice. Pay it by {{payBy}} to keep your Bed for {{term}}.',
     'Bạn còn hóa đơn quá hạn. Hãy thanh toán trước {{payBy}} để giữ giường cho {{term}}.',
     '{term,payBy}')
ON CONFLICT (key) DO NOTHING;

INSERT INTO ntf_email_template (key, name, subject, body_html, transactional, subject_vi, body_html_vi) VALUES
  ('DEBT_REMINDER', 'Debt reminder', 'Pay your overdue Invoice by {{payBy}}',
   '<p>Hello {{name}},</p><p>You still owe an overdue Invoice. Pay it by {{payBy}} to keep your Bed for {{term}}.</p>',
   TRUE, 'Hãy thanh toán hóa đơn quá hạn trước {{payBy}}',
   '<p>Xin chào {{name}},</p><p>Bạn còn hóa đơn quá hạn. Hãy thanh toán trước {{payBy}} để giữ giường cho {{term}}.</p>')
ON CONFLICT (key) DO NOTHING;
