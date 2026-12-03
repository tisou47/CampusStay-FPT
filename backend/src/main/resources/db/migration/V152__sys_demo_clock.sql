-- Demo clock (demo servers only, DEMO_TOOLS=true): the offset added to real time, set by Admin › System › Demo data.
CREATE TABLE sys_demo_clock (
    id             SMALLINT     PRIMARY KEY CHECK (id = 1),
    offset_seconds BIGINT       NOT NULL DEFAULT 0 CHECK (offset_seconds >= 0),
    set_at         TIMESTAMPTZ,
    set_by         VARCHAR(120)
);
INSERT INTO sys_demo_clock (id, offset_seconds) VALUES (1, 0);
