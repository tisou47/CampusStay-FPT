-- Business time in the database follows the demo clock (spec "demo clock" §5.2). app_now() is now() plus the demo
-- clock's offset (0 on a server without the demo tools, where the offset is never set), and every column that took
-- its time from now() takes it from app_now() instead, so a row written after a jump carries the demo time even when
-- its INSERT leaves the column out. Real time stays on sessions, one-time tokens, sign-in limits and devices (they
-- follow the application's RealClock) and on Flyway's own history.
CREATE FUNCTION app_now() RETURNS TIMESTAMPTZ LANGUAGE sql STABLE AS $$
    SELECT now() + make_interval(secs => coalesce((SELECT offset_seconds FROM sys_demo_clock WHERE id = 1), 0))
$$;

DO $$
DECLARE c RECORD;
BEGIN
    FOR c IN
        SELECT table_name, column_name FROM information_schema.columns
        WHERE table_schema = current_schema() AND column_default = 'now()'
          AND table_name NOT IN ('auth_session', 'auth_action_token', 'auth_rate_event', 'ntf_device',
                                 'flyway_schema_history')
          AND NOT (table_name = 'auth_student' AND column_name = 'synced_at')
    LOOP
        EXECUTE format('ALTER TABLE %I ALTER COLUMN %I SET DEFAULT app_now()', c.table_name, c.column_name);
    END LOOP;
END
$$;
