-- The bank simulator (user decision 04/12/2026, for the demo): on, a student's "I have transferred" pays the Invoice
-- at once, as a bank notification (SePay) would; off (the default), the claim waits for a Manager (ADR-22).
INSERT INTO cfg_parameter (key, section, label, value_type, value, helper, sort_order, used_in) VALUES
  ('payment.bank_simulator', 'Payments', 'Bank simulator (SePay): a reported transfer is paid at once', 'BOOL', 'false',
     'Demo only: stands in for the bank''s notification. Off, Managers confirm each transfer', 9, 'Payment claims')
ON CONFLICT (key) DO NOTHING;
