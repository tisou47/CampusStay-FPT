-- =====================================================================
-- CampusStay FPT — V194: students check out themselves in CampusStay (self-
-- service check-out), so the notices stop sending them to the desk. Only a
-- template whose text is still the one V49/V55 wrote is changed: an Admin's
-- own wording stays.
-- =====================================================================

UPDATE ntf_template
SET body = 'Your stay in Room {{room}} is terminated. Check out in CampusStay by {{moveOutBy}}; My Room shows the reason.',
    body_vi = 'Hợp đồng ở phòng {{room}} của bạn bị chấm dứt. Hãy trả phòng trên CampusStay trước {{moveOutBy}}; lý do có trong Phòng của tôi.'
WHERE key = 'TERMINATION_NOTICE'
  AND body = 'Your stay in Room {{room}} is terminated. Check out at the desk by {{moveOutBy}}; My Room shows the reason.'
  AND body_vi = 'Hợp đồng ở phòng {{room}} của bạn bị chấm dứt. Hãy trả phòng tại quầy trước {{moveOutBy}}; lý do có trong Phòng của tôi.';

UPDATE ntf_email_template
SET body_html = '<p>Hello {{name}},</p><p>Your stay in Room {{room}} is terminated. Check out in CampusStay by {{moveOutBy}}: open My Room for the reason and the check-out.</p>',
    body_html_vi = '<p>Xin chào {{name}},</p><p>Hợp đồng ở phòng {{room}} của bạn bị chấm dứt. Hãy trả phòng trên CampusStay trước {{moveOutBy}}: mở Phòng của tôi để xem lý do và làm thủ tục trả phòng.</p>'
WHERE key = 'TERMINATION_NOTICE'
  AND body_html = '<p>Hello {{name}},</p><p>Your stay in Room {{room}} is terminated. Check out at the desk by {{moveOutBy}}. Open My Room in CampusStay for the reason and the settlement.</p>'
  AND body_html_vi = '<p>Xin chào {{name}},</p><p>Hợp đồng ở phòng {{room}} của bạn bị chấm dứt. Hãy trả phòng tại quầy trước {{moveOutBy}}. Mở Phòng của tôi trên CampusStay để xem lý do và quyết toán.</p>';

UPDATE ntf_template
SET body = 'Your Bed for {{term}} (Room {{room}}) is released: {{why}}. Check out in CampusStay by {{checkOutBy}}.',
    body_vi = 'Giường của bạn cho {{term}} (phòng {{room}}) đã được trả lại: {{why}}. Hãy trả phòng trên CampusStay trước {{checkOutBy}}.'
WHERE key = 'NEXT_TERM_CANCELLED'
  AND body = 'Your Bed for {{term}} (Room {{room}}) is released: {{why}}. Check out at the desk by {{checkOutBy}}.'
  AND body_vi = 'Giường của bạn cho {{term}} (phòng {{room}}) đã được trả lại: {{why}}. Hãy trả phòng tại quầy trước {{checkOutBy}}.';

UPDATE ntf_email_template
SET body_html = '<p>Hello {{name}},</p><p>Your Bed for {{term}} (Room {{room}}) is released: {{why}}. Check out in CampusStay by {{checkOutBy}}.</p>',
    body_html_vi = '<p>Xin chào {{name}},</p><p>Giường của bạn cho {{term}} (phòng {{room}}) đã được trả lại: {{why}}. Hãy trả phòng trên CampusStay trước {{checkOutBy}}.</p>'
WHERE key = 'NEXT_TERM_CANCELLED'
  AND body_html = '<p>Hello {{name}},</p><p>Your Bed for {{term}} (Room {{room}}) is released: {{why}}. Check out at the desk by {{checkOutBy}}.</p>'
  AND body_html_vi = '<p>Xin chào {{name}},</p><p>Giường của bạn cho {{term}} (phòng {{room}}) đã được trả lại: {{why}}. Hãy trả phòng tại quầy trước {{checkOutBy}}.</p>';
