ALTER TABLE work_sessions ADD COLUMN session_mode varchar(16);

UPDATE work_sessions
SET session_mode = CASE
    WHEN upper(ltrim(reason)) LIKE '[TEST]%' OR upper(ltrim(reason)) LIKE '[ТЕСТ]%' THEN 'TEST'
    ELSE 'REAL'
END;

-- Preserve immutable history, but remove the legacy marker from sessions that have not started yet.
UPDATE work_sessions
SET reason = regexp_replace(reason, '^[[:space:]]*\[(TEST|ТЕСТ)\][[:space:]]*', '', 'i')
WHERE session_mode = 'TEST' AND status = 'PLANNED';

ALTER TABLE work_sessions ALTER COLUMN session_mode SET DEFAULT 'REAL';
ALTER TABLE work_sessions ALTER COLUMN session_mode SET NOT NULL;
ALTER TABLE work_sessions ADD CONSTRAINT chk_work_sessions_session_mode
    CHECK (session_mode IN ('REAL', 'TEST'));

CREATE INDEX idx_work_sessions_mode_ended_at
    ON work_sessions(session_mode, ended_at DESC);

CREATE OR REPLACE FUNCTION guard_work_session_mode_after_start()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.session_mode IS DISTINCT FROM NEW.session_mode
       AND (OLD.status <> 'PLANNED' OR NEW.status <> 'PLANNED') THEN
        RAISE EXCEPTION 'work session mode is immutable after start'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_work_session_mode_after_start ON work_sessions;
CREATE TRIGGER trg_work_session_mode_after_start
BEFORE UPDATE OF session_mode ON work_sessions
FOR EACH ROW EXECUTE FUNCTION guard_work_session_mode_after_start();
