-- SnowOps v28: keep one operation inside one weather/settlement boundary.
-- Command idempotency is implemented in the application; this migration closes
-- the same aggregate invariant for every database writer.

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM work_operations o
        JOIN weather_events e ON e.id = o.weather_event_id
        WHERE e.settlement_id <> o.settlement_id
    ) THEN
        RAISE EXCEPTION 'Existing work operation references weather from another settlement';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM work_sessions w
        JOIN weather_events e ON e.id = w.weather_event_id
        WHERE e.settlement_id <> w.settlement_id
    ) THEN
        RAISE EXCEPTION 'Existing work session references weather from another settlement';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM work_sessions w
        JOIN work_operations o ON o.id = w.operation_id
        WHERE o.settlement_id <> w.settlement_id
    ) THEN
        RAISE EXCEPTION 'Existing work session references an operation from another settlement';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM work_sessions w
        JOIN work_operations o ON o.id = w.operation_id
        WHERE o.weather_event_id IS NOT NULL
          AND w.weather_event_id IS NOT NULL
          AND o.weather_event_id <> w.weather_event_id
    ) THEN
        RAISE EXCEPTION 'Existing operation contains conflicting work-session weather events';
    END IF;

    IF EXISTS (
        SELECT w.operation_id
        FROM work_sessions w
        JOIN work_operations o ON o.id = w.operation_id
        WHERE o.weather_event_id IS NULL AND w.weather_event_id IS NOT NULL
        GROUP BY w.operation_id
        HAVING count(DISTINCT w.weather_event_id) > 1
    ) THEN
        RAISE EXCEPTION 'Existing operation contains multiple weather events and cannot be normalized automatically';
    END IF;
END $$;

-- Repair the exact legacy state exposed by the old application path: an
-- operation stayed unbound while one or more linked sessions already carried
-- one consistent weather event. Immutable published rows remain untouched.
UPDATE work_operations o
SET weather_event_id = inferred.weather_event_id,
    updated_at = now()
FROM (
    SELECT w.operation_id, max(w.weather_event_id::text)::uuid AS weather_event_id
    FROM work_sessions w
    WHERE w.operation_id IS NOT NULL AND w.weather_event_id IS NOT NULL
    GROUP BY w.operation_id
    HAVING count(DISTINCT w.weather_event_id) = 1
) inferred
WHERE o.id = inferred.operation_id
  AND o.weather_event_id IS NULL;

-- Keep mutable legacy children aligned with a now-bound parent. Published
-- sessions stay untouched because their signed history is immutable.
UPDATE work_sessions w
SET weather_event_id = o.weather_event_id
FROM work_operations o
WHERE w.operation_id = o.id
  AND o.weather_event_id IS NOT NULL
  AND w.weather_event_id IS NULL
  AND w.status <> 'PUBLISHED';

CREATE OR REPLACE FUNCTION snowops_guard_operation_weather_scope()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.weather_event_id IS NOT NULL AND NOT EXISTS (
        SELECT 1
        FROM weather_events e
        WHERE e.id = NEW.weather_event_id
          AND e.settlement_id = NEW.settlement_id
    ) THEN
        RAISE EXCEPTION 'Work operation weather must belong to the same settlement';
    END IF;

    IF TG_OP = 'UPDATE' THEN
        IF OLD.weather_event_id IS NULL
           AND NEW.weather_event_id IS NOT NULL
           AND EXISTS (
               SELECT 1
               FROM work_sessions w
               WHERE w.operation_id = OLD.id
                 AND w.status = 'PUBLISHED'
                 AND w.weather_event_id IS NULL
           ) THEN
            RAISE EXCEPTION 'Cannot bind operation weather across immutable published sessions without weather';
        END IF;

        IF OLD.weather_event_id IS NOT NULL
           AND NEW.weather_event_id IS DISTINCT FROM OLD.weather_event_id
           AND EXISTS (SELECT 1 FROM work_sessions w WHERE w.operation_id = OLD.id) THEN
            RAISE EXCEPTION 'Bound work operation weather is immutable after session creation';
        END IF;
    END IF;

    IF EXISTS (
        SELECT 1
        FROM work_sessions w
        WHERE w.operation_id = NEW.id
          AND w.settlement_id <> NEW.settlement_id
    ) THEN
        RAISE EXCEPTION 'Work operation settlement must match all linked sessions';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM work_sessions w
        WHERE w.operation_id = NEW.id
          AND w.weather_event_id IS NOT NULL
          AND w.weather_event_id IS DISTINCT FROM NEW.weather_event_id
    ) THEN
        RAISE EXCEPTION 'Work operation weather must match all linked sessions';
    END IF;

    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_work_operation_weather_scope ON work_operations;
CREATE TRIGGER trg_work_operation_weather_scope
BEFORE INSERT OR UPDATE OF settlement_id, weather_event_id ON work_operations
FOR EACH ROW EXECUTE FUNCTION snowops_guard_operation_weather_scope();

CREATE OR REPLACE FUNCTION snowops_inherit_operation_weather()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.weather_event_id IS NULL AND NEW.weather_event_id IS NOT NULL THEN
        UPDATE work_sessions
        SET weather_event_id = NEW.weather_event_id
        WHERE operation_id = NEW.id
          AND weather_event_id IS NULL
          AND status <> 'PUBLISHED';
    END IF;
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_work_operation_weather_inheritance ON work_operations;
CREATE TRIGGER trg_work_operation_weather_inheritance
AFTER UPDATE OF weather_event_id ON work_operations
FOR EACH ROW EXECUTE FUNCTION snowops_inherit_operation_weather();

CREATE OR REPLACE FUNCTION snowops_guard_operation_scope()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    parent_settlement_id uuid;
    parent_weather_event_id uuid;
BEGIN
    IF NEW.weather_event_id IS NOT NULL AND NOT EXISTS (
        SELECT 1
        FROM weather_events e
        WHERE e.id = NEW.weather_event_id
          AND e.settlement_id = NEW.settlement_id
    ) THEN
        RAISE EXCEPTION 'Work session weather must belong to the same settlement';
    END IF;

    IF NEW.operation_id IS NOT NULL THEN
        SELECT o.settlement_id, o.weather_event_id
        INTO parent_settlement_id, parent_weather_event_id
        FROM work_operations o
        WHERE o.id = NEW.operation_id;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Work session operation does not exist';
        END IF;

        IF parent_settlement_id <> NEW.settlement_id THEN
            RAISE EXCEPTION 'Work session operation must belong to the same settlement';
        END IF;

        IF parent_weather_event_id IS DISTINCT FROM NEW.weather_event_id THEN
            RAISE EXCEPTION 'Work session weather must match the operation weather';
        END IF;
    END IF;

    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_work_session_operation_scope ON work_sessions;
CREATE TRIGGER trg_work_session_operation_scope
BEFORE INSERT OR UPDATE OF operation_id, settlement_id, weather_event_id ON work_sessions
FOR EACH ROW EXECUTE FUNCTION snowops_guard_operation_scope();
