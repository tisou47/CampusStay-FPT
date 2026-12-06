-- A furniture item's status follows its open Maintenance Requests, whoever opened them (user decision 03/12/2026):
-- a request a student reported (or any request) on an item makes it Broken until the repair starts, In repair while
-- it is In progress. Before, only a damage an inspection, an inventory or a check-out recorded changed the status, so
-- an air conditioner a student reported stayed "In use" for the whole repair.
--   * an open request (Submitted, Assigned) → Broken, unless it was opened only for wear (a Worn item stays In use
--     while its repair waits, user decision 27/11/2026);
--   * a request In progress → In repair;
--   * the request resolved: the item is Good again (FurnitureService, on "Resolved", as before);
--   * the request moved to another item, or back from In progress: the item goes back to In use (In store) when
--     nothing else holds it, a damage an inspection recorded (Damaged, Missing) stays Broken.
-- A trigger on mnt_request, so every way a request changes (the desk, the student, the scheduler, demo data) counts.

CREATE OR REPLACE FUNCTION inv_sync_item_with_requests(p_item BIGINT, p_request BIGINT) RETURNS VOID
    LANGUAGE plpgsql AS
$$
DECLARE
    v_status    VARCHAR(10);
    v_condition VARCHAR(10);
    v_room      BIGINT;
    v_base      VARCHAR(10);
    v_target    VARCHAR(10);
    v_code      VARCHAR(20);
    v_by        BIGINT;
    v_req_state VARCHAR(12);
BEGIN
    SELECT status, condition, room_id INTO v_status, v_condition, v_room
    FROM inv_furniture_item WHERE id = p_item FOR UPDATE;
    IF NOT FOUND OR v_status = 'DISPOSED' THEN
        RETURN;
    END IF;
    v_base := CASE WHEN v_room IS NULL THEN 'IN_STORE' ELSE 'IN_USE' END;
    IF EXISTS (SELECT 1 FROM mnt_request WHERE furniture_item_id = p_item AND status = 'IN_PROGRESS') THEN
        v_target := 'IN_REPAIR';
    ELSIF EXISTS (SELECT 1 FROM mnt_request WHERE furniture_item_id = p_item AND status IN ('SUBMITTED', 'ASSIGNED')
                    AND coalesce(rule_condition, '') <> 'WORN') THEN
        v_target := 'BROKEN';
    ELSE
        SELECT status INTO v_req_state FROM mnt_request WHERE id = p_request;
        -- Resolved or closed: FurnitureService makes the repaired item Good and In use (In store).
        IF v_req_state IN ('RESOLVED', 'CLOSED')
           AND EXISTS (SELECT 1 FROM mnt_request WHERE id = p_request AND furniture_item_id = p_item) THEN
            RETURN;
        END IF;
        IF v_status = 'IN_REPAIR'
           OR (v_status = 'BROKEN' AND coalesce(v_condition, 'GOOD') IN ('GOOD', 'WORN')) THEN
            v_target := v_base;
        ELSE
            RETURN;
        END IF;
    END IF;
    IF v_target = v_status THEN
        RETURN;
    END IF;
    SELECT code, coalesce(assignee_id, reporter_id) INTO v_code, v_by FROM mnt_request WHERE id = p_request;
    UPDATE inv_furniture_item SET status = v_target, updated_at = now(), version = version + 1 WHERE id = p_item;
    IF v_by IS NOT NULL THEN
        INSERT INTO inv_furniture_event (item_id, kind, from_value, to_value, reason, by_user, at)
        VALUES (p_item, 'STATUS',
                CASE v_status WHEN 'IN_USE' THEN 'In use' WHEN 'BROKEN' THEN 'Broken' WHEN 'IN_REPAIR' THEN 'In repair'
                              WHEN 'IN_STORE' THEN 'In store' ELSE v_status END,
                CASE v_target WHEN 'IN_USE' THEN 'In use' WHEN 'BROKEN' THEN 'Broken' WHEN 'IN_REPAIR' THEN 'In repair'
                              ELSE 'In store' END,
                'Maintenance request ' || coalesce(v_code, '') ||
                CASE v_target WHEN 'IN_REPAIR' THEN ' in progress' WHEN 'BROKEN' THEN ' open' ELSE ' no longer open' END,
                v_by, now());
    END IF;
END;
$$;

CREATE OR REPLACE FUNCTION mnt_request_sync_furniture() RETURNS TRIGGER
    LANGUAGE plpgsql AS
$$
BEGIN
    IF NEW.furniture_item_id IS NOT NULL THEN
        PERFORM inv_sync_item_with_requests(NEW.furniture_item_id, NEW.id);
    END IF;
    IF TG_OP = 'UPDATE' AND OLD.furniture_item_id IS NOT NULL
       AND OLD.furniture_item_id IS DISTINCT FROM NEW.furniture_item_id THEN
        PERFORM inv_sync_item_with_requests(OLD.furniture_item_id, NEW.id);
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_mnt_request_sync_furniture
    AFTER INSERT OR UPDATE OF status, furniture_item_id, rule_condition ON mnt_request
    FOR EACH ROW EXECUTE FUNCTION mnt_request_sync_furniture();

-- The items under repair now take their status (an air conditioner a student reported shows Broken or In repair).
SELECT inv_sync_item_with_requests(r.furniture_item_id, r.id)
FROM (SELECT DISTINCT ON (furniture_item_id) furniture_item_id, id FROM mnt_request
      WHERE furniture_item_id IS NOT NULL AND status IN ('SUBMITTED', 'ASSIGNED', 'IN_PROGRESS')
      ORDER BY furniture_item_id, id DESC) r;
