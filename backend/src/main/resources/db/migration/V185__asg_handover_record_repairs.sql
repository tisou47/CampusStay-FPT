-- Report 1 follows its repairs (user decision 02/12/2026, ADR-33). An item the Room's record (report 1) found Worn,
-- Damaged or Missing keeps that snapshot in baseline_condition, and now also records the Maintenance Request that
-- repaired it and when it was done:
--   * report 1 shows the item Good again, repaired by MR-… at that time;
--   * report 2 is compared with the record as it stood when the student filed (repaired before → Good);
--   * the Final keeps the request linked while it is open, and counts the item Good once it was repaired before the
--     Final (unless the student or Staff found a new damage).
ALTER TABLE asg_handover_item
    ADD COLUMN baseline_repair_code VARCHAR(20),
    ADD COLUMN baseline_repaired_at TIMESTAMPTZ;

-- Inventories already open: the request filed on the item before the inventory opened (it came from report 1) and
-- done since: closed, or resolved while nobody lives in the Room.
UPDATE asg_handover_item t
SET baseline_repair_code = x.code,
    baseline_repaired_at = x.done_at
FROM (SELECT i.handover_id, i.furniture_item_id, r.code, r.done_at
      FROM asg_handover_item i
      JOIN asg_handover h ON h.id = i.handover_id
      CROSS JOIN LATERAL (SELECT m.code, coalesce(m.closed_at, m.resolved_at) AS done_at
              FROM mnt_request m
              WHERE m.room_id = h.room_id AND m.furniture_item_id = i.furniture_item_id
                AND m.reported_at <= coalesce(h.opened_at, m.reported_at)
                AND (m.status = 'CLOSED'
                     OR (m.status = 'RESOLVED' AND NOT EXISTS (
                            SELECT 1 FROM asg_allocation a JOIN inv_bed b ON b.id = a.bed_id
                            WHERE b.room_id = m.room_id AND a.status = 'ACTIVE' AND a.resident_at IS NOT NULL)))
                AND coalesce(m.closed_at, m.resolved_at) IS NOT NULL
              ORDER BY m.id DESC
              LIMIT 1) r
      WHERE h.status <> 'CANCELLED'
        AND i.baseline_condition IN ('WORN', 'DAMAGED', 'MISSING')) x
WHERE t.handover_id = x.handover_id AND t.furniture_item_id = x.furniture_item_id;
