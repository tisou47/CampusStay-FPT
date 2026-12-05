-- =====================================================================
-- CampusStay FPT — V166: every Maintenance Request takes its priority from
-- Admin › Maintenance levels (user decision 03/12/2026). V163 re-applied the
-- rules only to requests whose basis it could find; the others (older
-- furniture findings, the demo data) kept a priority "chosen by hand" and the
-- request page said so. Now every request has a basis and its priority, open
-- or closed, is the one the levels give.
--
-- mnt_apply_priority_rules() does it in one statement; the demo scripts call
-- it after loading their requests, so the demo data follows the levels too.
-- It mirrors MaintenanceLevels (Java): a student's request by category and
-- urgency (the rule for the category wins), a failed checklist item by its
-- severity, a furniture item by its type and condition (the rule for the
-- type wins); Medium when no rule applies.
-- =====================================================================

CREATE OR REPLACE FUNCTION mnt_apply_priority_rules() RETURNS INTEGER
LANGUAGE plpgsql AS $$
DECLARE
    changed INTEGER;
BEGIN
    -- 1 · The basis of the requests that have none: what the inspection found, otherwise the furniture item's
    --     condition by the title ("… is missing" = Missing), otherwise Damaged.
    UPDATE mnt_request m SET rule_severity = i.severity
    FROM mnt_inspection_result r JOIN mnt_checklist_item i ON i.id = r.item_id
    WHERE r.created_request_id = m.id AND m.source <> 'STUDENT'
      AND m.rule_severity IS NULL AND m.rule_condition IS NULL;

    UPDATE mnt_request m SET rule_condition = c.condition
    FROM mnt_inspection_room_check c
    WHERE c.created_request_id = m.id AND c.condition IN ('WORN', 'DAMAGED', 'MISSING') AND m.source <> 'STUDENT'
      AND m.rule_severity IS NULL AND m.rule_condition IS NULL;

    UPDATE mnt_request SET rule_condition = CASE WHEN title LIKE '% is missing' THEN 'MISSING' ELSE 'DAMAGED' END
    WHERE source <> 'STUDENT' AND rule_severity IS NULL AND rule_condition IS NULL;

    -- 2 · The priority the levels give.
    WITH target AS (
        SELECT m.id,
               coalesce(CASE
                   WHEN m.source = 'STUDENT' THEN (
                       SELECT r.priority_code FROM mnt_priority_rule r
                       WHERE r.kind = 'STUDENT' AND r.urgency = m.urgency
                         AND (r.category = m.category OR r.category IS NULL)
                       ORDER BY r.category IS NULL LIMIT 1)
                   WHEN m.rule_severity IS NOT NULL THEN (
                       SELECT s.priority_code FROM mnt_severity_level s WHERE s.code = m.rule_severity)
                   ELSE (
                       SELECT r.priority_code FROM mnt_priority_rule r
                       WHERE r.kind = 'FURNITURE' AND r.condition = m.rule_condition
                         AND (r.furniture_type_id = fi.furniture_type_id OR r.furniture_type_id IS NULL)
                       ORDER BY r.furniture_type_id IS NULL LIMIT 1)
               END, 'MEDIUM') AS priority
        FROM mnt_request m LEFT JOIN inv_furniture_item fi ON fi.id = m.furniture_item_id
    )
    UPDATE mnt_request m SET priority = t.priority
    FROM target t
    WHERE t.id = m.id AND m.priority IS DISTINCT FROM t.priority
      AND EXISTS (SELECT 1 FROM mnt_priority_level p WHERE p.code = t.priority);
    GET DIAGNOSTICS changed = ROW_COUNT;
    RETURN changed;
END;
$$;

SELECT mnt_apply_priority_rules();
