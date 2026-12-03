-- A request a check-in inventory opened goes to the Staff member who found the item in the Room (user decision
-- 03/12/2026), like an inspection's request goes to its inspector. The requests opened before (a spare brought from the
-- store, a Final checked in the Room) that still wait in the queue take that Staff member now.
WITH found AS (
    SELECT r.id AS request_id, coalesce(i.replaced_by, h.finalized_by) AS staff_id
    FROM mnt_request r
    JOIN asg_handover h ON r.description LIKE '%check-in inventory HO-' || lpad(h.id::text, 6, '0') || '%'
    LEFT JOIN asg_handover_item i ON i.handover_id = h.id AND i.furniture_item_id = r.furniture_item_id
    WHERE r.status = 'SUBMITTED' AND r.assignee_id IS NULL AND r.source = 'STAFF'
), staff AS (
    SELECT f.request_id, f.staff_id, u.display_name
    FROM found f JOIN auth_user u ON u.id = f.staff_id AND u.role = 'STAFF'
), assigned AS (
    UPDATE mnt_request r SET assignee_id = s.staff_id, status = 'ASSIGNED', version = r.version + 1
    FROM staff s WHERE r.id = s.request_id
    RETURNING r.id, s.display_name
)
INSERT INTO mnt_request_event (request_id, actor_id, actor_role, text, message, internal, at)
SELECT a.id, NULL, NULL, 'Assigned to ' || a.display_name || ' (found it in the Room)', NULL, FALSE, now()
FROM assigned a;

-- Any other request a Staff member's own work opened (a check-out, an inventory before the rule) and still waiting for
-- someone goes to that Staff member; a student's request keeps waiting for routing.
WITH own AS (
    UPDATE mnt_request r SET assignee_id = r.reporter_id, status = 'ASSIGNED', version = r.version + 1
    FROM auth_user u
    WHERE u.id = r.reporter_id AND u.role = 'STAFF'
      AND r.status = 'SUBMITTED' AND r.assignee_id IS NULL AND r.source IN ('STAFF', 'INSPECTION')
    RETURNING r.id, u.display_name
)
INSERT INTO mnt_request_event (request_id, actor_id, actor_role, text, message, internal, at)
SELECT o.id, NULL, NULL, 'Assigned to ' || o.display_name || ' (found it in the Room)', NULL, FALSE, now()
FROM own o;
