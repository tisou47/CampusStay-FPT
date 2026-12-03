-- =====================================================================
-- CampusStay FPT — V173: a Room's reading far above its last one is refused
-- as a typo (a digit too many at check-out was billed to the student).
-- Counted over the days since the last reading, at least 7.
-- =====================================================================

INSERT INTO cfg_parameter (key, section, label, value_type, value, helper, sort_order, used_in) VALUES
  ('utility.max_kwh_per_day', 'Room handover', 'Electricity one Room can use per day (kWh)', 'DECIMAL', '100',
     'A reading beyond it since the last one is refused as a typo (over at least 7 days). 0: no limit.', 80,
     'Check-out, turnover and inspection readings'),
  ('utility.max_m3_per_day', 'Room handover', 'Water one Room can use per day (m³)', 'DECIMAL', '10',
     'A reading beyond it since the last one is refused as a typo (over at least 7 days). 0: no limit.', 81,
     'Check-out, turnover and inspection readings')
ON CONFLICT (key) DO NOTHING;
