-- =====================================================================
-- CampusStay FPT — V179: what students are told when a round of the
-- two-round assignment is published (spec 2026-12-04 §7.3).
-- NOT_PLACED when Round 1 found no roommates or suitable Room (the choice
-- of Round 2 or a refund); NO_BED_LEFT when Round 2 found no Bed either.
-- =====================================================================

INSERT INTO ntf_template (key, event, push, title_en, title_vi, body, body_vi, variables) VALUES
  ('NOT_PLACED', 'Round 1 was published without a Room for the student',
     TRUE, 'No Room for you in Round 1 yet', 'Vòng 1 chưa có phòng cho bạn',
     'No roommates or suitable Room were found for you in {{term}}: {{reason}} Choose Round 2 or a full Deposit refund by {{until}}. With no answer by then, the Application is cancelled and the Deposit refunded in full.',
     'Chưa tìm được bạn cùng phòng hoặc phòng phù hợp cho bạn trong {{term}}: {{reason}} Hãy chọn tham gia vòng 2 hoặc nhận hoàn đủ tiền cọc trước {{until}}. Nếu đến lúc đó bạn chưa trả lời, đơn sẽ bị hủy và tiền cọc được hoàn đủ.',
     '{term,reason,until}'),
  ('NO_BED_LEFT', 'Round 2 was published without a Bed for the student',
     TRUE, 'Your Application is cancelled', 'Đơn đăng ký đã bị hủy',
     'No Bed was left for you in {{term}} Round 2. Your Deposit of {{amount}} is refunded in full after a Manager approves.',
     'Không còn giường cho bạn trong vòng 2 của {{term}}. Tiền cọc {{amount}} được hoàn đủ sau khi Quản lý duyệt.',
     '{term,amount}')
ON CONFLICT (key) DO NOTHING;
