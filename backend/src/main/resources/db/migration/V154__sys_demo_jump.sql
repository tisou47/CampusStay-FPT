-- The demo clock's jump log (spec "demo page redesign" §5.1): each jump of Admin › Demo data › Demo clock, its
-- progress while it runs in the background, and what each job did. Times are real time, written by the application.
-- A stage reset empties it; a server start marks a jump left RUNNING as FAILED.
CREATE TABLE sys_demo_jump (
    id          BIGSERIAL    PRIMARY KEY,
    target      VARCHAR(80)  NOT NULL,
    label_vi    VARCHAR(200) NOT NULL,
    label_en    VARCHAR(200) NOT NULL,
    from_at     TIMESTAMPTZ,
    to_at       TIMESTAMPTZ,
    status      VARCHAR(8)   NOT NULL CHECK (status IN ('RUNNING', 'DONE', 'FAILED')),
    stops_total INT          NOT NULL DEFAULT 0,
    stops_done  INT          NOT NULL DEFAULT 0,
    current_job VARCHAR(60),
    results     JSONB        NOT NULL DEFAULT '[]',
    started_at  TIMESTAMPTZ  NOT NULL,
    finished_at TIMESTAMPTZ,
    started_by  VARCHAR(120)
);
-- One jump at a time.
CREATE UNIQUE INDEX ux_sys_demo_jump_running ON sys_demo_jump ((true)) WHERE status = 'RUNNING';
