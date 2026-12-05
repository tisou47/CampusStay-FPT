-- =====================================================================
-- CampusStay FPT — V186: the check-out notification carries the settlement.
-- Students no longer agree with or dispute the charges: Staff confirm the
-- check-out after checking the Room, and the student is told what was
-- settled (Utility Deposit held, final utility share, unpaid Invoices,
-- furniture damage) and the outcome: a refund waiting for a Manager, an
-- Invoice for the balance, or nothing left either way.
-- =====================================================================

UPDATE ntf_template SET
    body = 'Your check-out from Room {{room}} is complete. Settlement: Utility Deposit {{deposit}} − final utilities {{utility}} − unpaid Invoices {{unpaid}} − furniture damage {{damage}}. Your refund of {{amount}} is waiting for a Manager''s approval.',
    body_vi = 'Bạn đã hoàn tất trả phòng {{room}}. Quyết toán: cọc điện nước {{deposit}} − điện nước cuối {{utility}} − hóa đơn chưa trả {{unpaid}} − phí hư hỏng nội thất {{damage}}. Khoản hoàn {{amount}} đang chờ Quản lý duyệt.',
    variables = '{room,amount,deposit,utility,unpaid,damage}',
    updated_at = now()
WHERE key = 'CHECK_OUT_REFUND_PENDING';

UPDATE ntf_template SET
    body = 'Your check-out from Room {{room}} is complete. Settlement: Utility Deposit {{deposit}} − final utilities {{utility}} − unpaid Invoices {{unpaid}} − furniture damage {{damage}}. Nothing is left to pay or refund.',
    body_vi = 'Bạn đã hoàn tất trả phòng {{room}}. Quyết toán: cọc điện nước {{deposit}} − điện nước cuối {{utility}} − hóa đơn chưa trả {{unpaid}} − phí hư hỏng nội thất {{damage}}. Không còn khoản nào phải trả hoặc được hoàn.',
    variables = '{room,deposit,utility,unpaid,damage}',
    updated_at = now()
WHERE key = 'CHECK_OUT_COMPLETED';

INSERT INTO ntf_template (key, event, push, title_en, title_vi, body, body_vi, variables) VALUES
  ('CHECK_OUT_INVOICED', 'A resident completed check-out with a balance to pay', TRUE,
     'Check-out completed · Invoice {{amount}} · Room {{room}}',
     'Hoàn tất trả phòng · Hóa đơn {{amount}} · Phòng {{room}}',
     'Your check-out from Room {{room}} is complete. Settlement: Utility Deposit {{deposit}} − final utilities {{utility}} − unpaid Invoices {{unpaid}} − furniture damage {{damage}}. The deposit does not cover it: pay the Invoice of {{amount}} under Payments.',
     'Bạn đã hoàn tất trả phòng {{room}}. Quyết toán: cọc điện nước {{deposit}} − điện nước cuối {{utility}} − hóa đơn chưa trả {{unpaid}} − phí hư hỏng nội thất {{damage}}. Tiền cọc không đủ: hãy thanh toán hóa đơn {{amount}} trong mục Thanh toán.',
     '{room,amount,deposit,utility,unpaid,damage}')
ON CONFLICT (key) DO NOTHING;
