-- =====================================================================
-- CampusStay FPT — V180: jobs of the two-round assignment (spec
-- docs/superpowers/specs/2026-12-04-two-round-assignment-design.md §8).
-- Not-placed students are reminded before Round-2 registration closes and
-- refunded in full when it closes without their answer; Managers are warned
-- once before each round's publication deadline.
-- =====================================================================

-- Reminders sent for the Not-placed choice: 0 none, 1 the first, 2 the second.
ALTER TABLE app_application ADD COLUMN not_placed_reminders SMALLINT NOT NULL DEFAULT 0;

-- When the Managers were warned that a round's results are due (once per round).
ALTER TABLE cfg_term
    ADD COLUMN round1_warned_at TIMESTAMPTZ,
    ADD COLUMN round2_warned_at TIMESTAMPTZ;

INSERT INTO cfg_parameter (key, section, label, value_type, value, helper, sort_order, settings_group, used_in) VALUES
  ('round2.reminder_first_days', 'Deadlines and reminders',
     'First reminder to Not-placed students (days before Round 2 registration closes)',
     'INT', '3', NULL, 47, 'DEADLINES', 'Not-placed choice'),
  ('round2.reminder_second_days', 'Deadlines and reminders',
     'Second reminder to Not-placed students (days before Round 2 registration closes)',
     'INT', '1', NULL, 48, 'DEADLINES', 'Not-placed choice'),
  ('assignment.publish_warn_hours', 'Deadlines and reminders',
     'Warn Managers about unpublished round results before the deadline (hours)',
     'INT', '48', NULL, 49, 'DEADLINES', 'Assignment rounds')
ON CONFLICT (key) DO NOTHING;

INSERT INTO ntf_template (key, event, push, title_en, title_vi, body, body_vi, variables) VALUES
  ('NOT_PLACED_REMINDER', 'A Not-placed student has not chosen Round 2 or a refund yet',
     TRUE, 'Choose Round 2 or a refund', 'Hãy chọn đợt 2 hoặc hoàn cọc',
     'You have not chosen yet for {{term}}: go to Round 2 or take your Deposit back by {{until}}. With no answer by then, the Application is cancelled and the Deposit refunded in full.',
     'Bạn chưa chọn cho {{term}}: tham gia đợt 2 hoặc nhận lại tiền cọc trước {{until}}. Nếu đến lúc đó bạn chưa trả lời, đơn sẽ bị hủy và tiền cọc được hoàn đủ.',
     '{term,until}'),
  ('NOT_PLACED_EXPIRED', 'Round 2 registration closed without the Not-placed student''s choice',
     TRUE, 'Your Application is cancelled', 'Đơn đăng ký đã bị hủy',
     'Round 2 registration of {{term}} closed without your choice. Your Deposit of {{amount}} is refunded in full after a Manager approves.',
     'Đăng ký đợt 2 của {{term}} đã đóng mà bạn chưa chọn. Tiền cọc {{amount}} được hoàn đủ sau khi Quản lý duyệt.',
     '{term,amount}'),
  ('ROUND_RESULTS_DUE', 'A round of the assignment is not published close to its deadline',
     TRUE, 'Round {{round}} results are due', 'Sắp đến hạn công bố kết quả đợt {{round}}',
     'Round {{round}} of {{term}} is not published yet. Publish its results by {{dueAt}}.',
     'Kết quả đợt {{round}} của {{term}} chưa được công bố. Hãy công bố trước {{dueAt}}.',
     '{term,round,dueAt}')
ON CONFLICT (key) DO NOTHING;
