-- SnowOps v31: explicit driver-input closure and corrective-session lineage.
ALTER TABLE work_sessions
    ADD COLUMN driver_input_deadline_at timestamptz,
    ADD COLUMN driver_sync_reported_at timestamptz,
    ADD COLUMN driver_sync_confirmed_at timestamptz,
    ADD COLUMN driver_input_closed_at timestamptz,
    ADD COLUMN driver_input_closed_by varchar(255),
    ADD COLUMN driver_input_close_reason varchar(1200),
    ADD COLUMN driver_pending_gps_count integer NOT NULL DEFAULT 0,
    ADD COLUMN driver_pending_media_count integer NOT NULL DEFAULT 0,
    ADD COLUMN driver_last_local_gps_at timestamptz,
    ADD COLUMN corrective_parent_session_id uuid REFERENCES work_sessions(id);

ALTER TABLE work_sessions
    ADD CONSTRAINT chk_driver_pending_gps_non_negative CHECK (driver_pending_gps_count >= 0),
    ADD CONSTRAINT chk_driver_pending_media_non_negative CHECK (driver_pending_media_count >= 0),
    ADD CONSTRAINT chk_driver_sync_confirmation_consistent CHECK (
        driver_sync_confirmed_at IS NULL OR (driver_sync_reported_at IS NOT NULL
            AND driver_pending_gps_count = 0 AND driver_pending_media_count = 0)
    ),
    ADD CONSTRAINT chk_driver_input_closure_consistent CHECK (
        (driver_input_closed_at IS NULL AND driver_input_closed_by IS NULL AND driver_input_close_reason IS NULL)
        OR (driver_input_closed_at IS NOT NULL AND driver_input_closed_by IS NOT NULL AND driver_input_close_reason IS NOT NULL)
    ),
    ADD CONSTRAINT chk_corrective_parent_not_self CHECK (corrective_parent_session_id IS NULL OR corrective_parent_session_id <> id);

CREATE INDEX idx_work_sessions_driver_input_deadline
    ON work_sessions(driver_input_deadline_at)
    WHERE status = 'COMPLETED' AND driver_input_closed_at IS NULL;

CREATE INDEX idx_work_sessions_corrective_parent
    ON work_sessions(corrective_parent_session_id)
    WHERE corrective_parent_session_id IS NOT NULL;

UPDATE work_sessions
SET driver_input_deadline_at = COALESCE(ended_at, updated_at, now()) + interval '6 hours'
WHERE status = 'COMPLETED' AND driver_input_deadline_at IS NULL;

UPDATE work_sessions
SET driver_input_closed_at = COALESCE(updated_at, ended_at, now()),
    driver_input_closed_by = 'migration-v44',
    driver_input_close_reason = 'LEGACY_TERMINAL_STATUS'
WHERE status IN ('REVIEWED', 'PUBLISHED', 'CANCELLED')
  AND driver_input_closed_at IS NULL;


ALTER TABLE work_sessions
    ADD CONSTRAINT chk_completed_driver_input_window CHECK (
        status <> 'COMPLETED' OR driver_input_deadline_at IS NOT NULL OR driver_input_closed_at IS NOT NULL
    ),
    ADD CONSTRAINT chk_terminal_driver_input_closed CHECK (
        status NOT IN ('REVIEWED', 'PUBLISHED', 'CANCELLED') OR driver_input_closed_at IS NOT NULL
    );

CREATE OR REPLACE FUNCTION snowops_guard_driver_input_lifecycle()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.driver_input_deadline_at IS NOT NULL
       AND NEW.driver_input_deadline_at IS DISTINCT FROM OLD.driver_input_deadline_at THEN
        RAISE EXCEPTION 'Driver input deadline is immutable once assigned';
    END IF;

    IF OLD.driver_input_closed_at IS NOT NULL AND (
        NEW.driver_input_closed_at IS DISTINCT FROM OLD.driver_input_closed_at
        OR NEW.driver_input_closed_by IS DISTINCT FROM OLD.driver_input_closed_by
        OR NEW.driver_input_close_reason IS DISTINCT FROM OLD.driver_input_close_reason
        OR NEW.driver_sync_reported_at IS DISTINCT FROM OLD.driver_sync_reported_at
        OR NEW.driver_sync_confirmed_at IS DISTINCT FROM OLD.driver_sync_confirmed_at
        OR NEW.driver_pending_gps_count IS DISTINCT FROM OLD.driver_pending_gps_count
        OR NEW.driver_pending_media_count IS DISTINCT FROM OLD.driver_pending_media_count
        OR NEW.driver_last_local_gps_at IS DISTINCT FROM OLD.driver_last_local_gps_at
    ) THEN
        RAISE EXCEPTION 'Closed driver input state is immutable';
    END IF;
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_work_session_driver_input_lifecycle ON work_sessions;
CREATE TRIGGER trg_work_session_driver_input_lifecycle
BEFORE UPDATE OF driver_input_deadline_at, driver_sync_reported_at, driver_sync_confirmed_at,
    driver_input_closed_at, driver_input_closed_by, driver_input_close_reason,
    driver_pending_gps_count, driver_pending_media_count, driver_last_local_gps_at
ON work_sessions
FOR EACH ROW EXECUTE FUNCTION snowops_guard_driver_input_lifecycle();

CREATE OR REPLACE FUNCTION snowops_guard_corrective_session_lineage()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    parent_operation uuid;
    parent_settlement uuid;
    parent_status varchar(32);
BEGIN
    IF TG_OP = 'UPDATE' AND NEW.corrective_parent_session_id IS DISTINCT FROM OLD.corrective_parent_session_id THEN
        RAISE EXCEPTION 'Corrective parent session is immutable';
    END IF;
    IF NEW.corrective_parent_session_id IS NULL THEN
        RETURN NEW;
    END IF;

    SELECT operation_id, settlement_id, status INTO parent_operation, parent_settlement, parent_status
    FROM work_sessions WHERE id = NEW.corrective_parent_session_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Corrective parent session does not exist';
    END IF;
    IF parent_status NOT IN ('COMPLETED', 'REVIEWED') THEN
        RAISE EXCEPTION 'Corrective parent session must be completed or reviewed';
    END IF;
    IF parent_operation IS NULL OR NEW.operation_id IS DISTINCT FROM parent_operation THEN
        RAISE EXCEPTION 'Corrective session must belong to the parent operation';
    END IF;
    IF NEW.settlement_id IS DISTINCT FROM parent_settlement THEN
        RAISE EXCEPTION 'Corrective session must belong to the parent settlement';
    END IF;
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_work_session_corrective_lineage ON work_sessions;
CREATE TRIGGER trg_work_session_corrective_lineage
BEFORE INSERT OR UPDATE OF corrective_parent_session_id, operation_id, settlement_id ON work_sessions
FOR EACH ROW EXECUTE FUNCTION snowops_guard_corrective_session_lineage();
