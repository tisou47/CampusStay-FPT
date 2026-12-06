-- =====================================================================
-- CampusStay FPT — V188: how long Staff may flag the check-out of a stay a
-- Manager ended (spec 2026-12-06-self-service-check-out-design.md,
-- Termination). Its refund is paid after that.
-- =====================================================================
INSERT INTO cfg_parameter (key, section, label, value_type, value, helper, sort_order, used_in) VALUES
  ('checkout.flag_days', 'Room handover',
     'Days Staff may flag the check-out of an ended stay (its refund is paid after)',
     'INT', '7', NULL, 322, 'Check-out refunds')
ON CONFLICT (key) DO NOTHING;
