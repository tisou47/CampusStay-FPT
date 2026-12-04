-- =====================================================================
-- CampusStay FPT — V161: Admin-configurable maintenance levels
-- (user decision 02/12/2026). The priority levels of a Maintenance Request
-- (High/Medium/Low), the severity levels of an inspection checklist item
-- (Critical/Major/Minor/Trivial) and the rules that give a new request its
-- priority were fixed in code; Admin › Maintenance levels now manages them.
-- The seeds reproduce the former behaviour exactly.
-- =====================================================================

-- Priority levels. "urgent": a request created with this level by an
-- inspection or a furniture finding uses the Block's urgent SLA timer, and it
-- counts as urgent on the dashboards. Codes never change once created.
CREATE TABLE mnt_priority_level (
    code        VARCHAR(8)   PRIMARY KEY,
    name        VARCHAR(40)  NOT NULL,                -- English
    name_vi     VARCHAR(40)  NOT NULL,
    tone        VARCHAR(10)  NOT NULL DEFAULT 'NEUTRAL'
                CHECK (tone IN ('DANGER', 'WARNING', 'INFO', 'SUCCESS', 'NEUTRAL')),
    urgent      BOOLEAN      NOT NULL DEFAULT FALSE,
    active      BOOLEAN      NOT NULL DEFAULT TRUE,
    rank        SMALLINT     NOT NULL,                -- 1 = most pressing
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT app_now()
);
CREATE UNIQUE INDEX ux_mnt_priority_name ON mnt_priority_level (lower(name));
CREATE UNIQUE INDEX ux_mnt_priority_name_vi ON mnt_priority_level (lower(name_vi));

INSERT INTO mnt_priority_level (code, name, name_vi, tone, urgent, rank) VALUES
  ('HIGH', 'High', 'Cao', 'DANGER', TRUE, 1),
  ('MEDIUM', 'Medium', 'Trung bình', 'WARNING', FALSE, 2),
  ('LOW', 'Low', 'Thấp', 'NEUTRAL', FALSE, 3);

-- Severity levels of a checklist item: a failed item opens a request with the
-- level's priority. Published versions keep the code they were saved with.
CREATE TABLE mnt_severity_level (
    code          VARCHAR(8)   PRIMARY KEY,
    name          VARCHAR(40)  NOT NULL,
    name_vi       VARCHAR(40)  NOT NULL,
    priority_code VARCHAR(8)   NOT NULL REFERENCES mnt_priority_level (code),
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    rank          SMALLINT     NOT NULL,              -- 1 = most serious
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT app_now()
);
CREATE UNIQUE INDEX ux_mnt_severity_name ON mnt_severity_level (lower(name));
CREATE UNIQUE INDEX ux_mnt_severity_name_vi ON mnt_severity_level (lower(name_vi));

INSERT INTO mnt_severity_level (code, name, name_vi, priority_code, rank) VALUES
  ('CRITICAL', 'Critical', 'Nghiêm trọng', 'HIGH', 1),
  ('MAJOR', 'Major', 'Lớn', 'MEDIUM', 2),
  ('MINOR', 'Minor', 'Nhẹ', 'LOW', 3),
  ('TRIVIAL', 'Trivial', 'Không đáng kể', 'LOW', 4);

-- Rules giving a new request its priority:
--  STUDENT   a student's request, by the urgency the student chose;
--  FURNITURE an item found Worn, Damaged or Missing (inspection, check-in
--            inventory, check-out, Room visit), by furniture type (NULL = any
--            type) and condition; the rule for the item's own type wins.
CREATE TABLE mnt_priority_rule (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    kind              VARCHAR(10)  NOT NULL CHECK (kind IN ('STUDENT', 'FURNITURE')),
    urgency           VARCHAR(8)   CHECK (urgency IN ('NORMAL', 'URGENT')),
    furniture_type_id BIGINT       REFERENCES inv_furniture_type (id) ON DELETE CASCADE,
    condition         VARCHAR(10)  CHECK (condition IN ('WORN', 'DAMAGED', 'MISSING')),
    priority_code     VARCHAR(8)   NOT NULL REFERENCES mnt_priority_level (code),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT app_now(),
    CONSTRAINT ck_mnt_rule_shape CHECK (
        (kind = 'STUDENT' AND urgency IS NOT NULL AND furniture_type_id IS NULL AND condition IS NULL)
        OR (kind = 'FURNITURE' AND urgency IS NULL AND condition IS NOT NULL))
);
CREATE UNIQUE INDEX ux_mnt_rule_student ON mnt_priority_rule (urgency) WHERE kind = 'STUDENT';
CREATE UNIQUE INDEX ux_mnt_rule_furniture ON mnt_priority_rule (coalesce(furniture_type_id, 0), condition)
    WHERE kind = 'FURNITURE';

INSERT INTO mnt_priority_rule (kind, urgency, condition, priority_code) VALUES
  ('STUDENT', 'URGENT', NULL, 'HIGH'),
  ('STUDENT', 'NORMAL', NULL, 'MEDIUM'),
  ('FURNITURE', NULL, 'WORN', 'MEDIUM'),
  ('FURNITURE', NULL, 'DAMAGED', 'MEDIUM'),
  ('FURNITURE', NULL, 'MISSING', 'MEDIUM');

-- The fixed lists become references to the configured levels.
ALTER TABLE mnt_request DROP CONSTRAINT IF EXISTS mnt_request_priority_check;
ALTER TABLE mnt_request ADD CONSTRAINT fk_mnt_request_priority
    FOREIGN KEY (priority) REFERENCES mnt_priority_level (code);

ALTER TABLE mnt_checklist_item DROP CONSTRAINT IF EXISTS mnt_checklist_item_severity_check;
ALTER TABLE mnt_checklist_item ADD CONSTRAINT fk_mnt_checklist_item_severity
    FOREIGN KEY (severity) REFERENCES mnt_severity_level (code);

-- Reports: the level's label and whether it counts as urgent.
CREATE OR REPLACE VIEW rpt_v_maintenance AS
SELECT m.id, m.code, m.term_id, m.building_id, m.room_code, m.category, m.priority, m.urgency, m.source, m.status,
       m.assignee_id, m.reported_at, m.resolved_at, m.closed_at, m.sla_due_at,
       p.name AS priority_label, p.urgent AS priority_urgent
FROM mnt_request m
JOIN mnt_priority_level p ON p.code = m.priority;
