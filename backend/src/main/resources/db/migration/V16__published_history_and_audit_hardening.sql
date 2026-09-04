-- A published work session is a financial/history document. Freeze every field
-- that can change the meaning of a published report while still allowing a
-- driver link to be revoked as a security operation.
CREATE OR REPLACE FUNCTION snowops_prevent_published_session_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'PUBLISHED' AND ROW(
        NEW.settlement_id, NEW.weather_event_id, NEW.cleaning_plan_id, NEW.contractor_id, NEW.vehicle_id,
        NEW.driver_name, NEW.status, NEW.reason, NEW.started_at, NEW.ended_at,
        NEW.paused_started_at, NEW.paused_seconds,
        NEW.hourly_rate_kopecks, NEW.min_billable_minutes, NEW.billing_mode, NEW.fixed_fee_kopecks,
        NEW.rounding_minutes, NEW.planned_comment, NEW.driver_comment, NEW.admin_comment, NEW.public_comment,
        NEW.media_capture_enabled, NEW.photo_interval_seconds, NEW.video_capture_enabled,
        NEW.video_clip_seconds, NEW.video_interval_seconds,
        NEW.driver_consent_accepted_at, NEW.driver_consent_name, NEW.driver_consent_text_version,
        NEW.driver_consent_remote_addr, NEW.created_by_username
    ) IS DISTINCT FROM ROW(
        OLD.settlement_id, OLD.weather_event_id, OLD.cleaning_plan_id, OLD.contractor_id, OLD.vehicle_id,
        OLD.driver_name, OLD.status, OLD.reason, OLD.started_at, OLD.ended_at,
        OLD.paused_started_at, OLD.paused_seconds,
        OLD.hourly_rate_kopecks, OLD.min_billable_minutes, OLD.billing_mode, OLD.fixed_fee_kopecks,
        OLD.rounding_minutes, OLD.planned_comment, OLD.driver_comment, OLD.admin_comment, OLD.public_comment,
        OLD.media_capture_enabled, OLD.photo_interval_seconds, OLD.video_capture_enabled,
        OLD.video_clip_seconds, OLD.video_interval_seconds,
        OLD.driver_consent_accepted_at, OLD.driver_consent_name, OLD.driver_consent_text_version,
        OLD.driver_consent_remote_addr, OLD.created_by_username
    ) THEN
        RAISE EXCEPTION 'Published SnowOps work session is immutable';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_work_sessions_immutable_after_publish ON work_sessions;
CREATE TRIGGER trg_work_sessions_immutable_after_publish
BEFORE UPDATE ON work_sessions
FOR EACH ROW EXECUTE FUNCTION snowops_prevent_published_session_mutation();

ALTER TABLE reports DROP CONSTRAINT IF EXISTS chk_report_snapshot_sha256;
ALTER TABLE reports ADD CONSTRAINT chk_report_snapshot_sha256 CHECK (
    snapshot_sha256 IS NULL OR snapshot_sha256 ~ '^[0-9a-f]{64}$'
);

ALTER TABLE reports DROP CONSTRAINT IF EXISTS chk_report_snapshot_version;
ALTER TABLE reports ADD CONSTRAINT chk_report_snapshot_version CHECK (
    snapshot_version IS NULL OR snapshot_version > 0
);

-- Audit events are append-only. Deletion remains possible only as part of
-- deleting an object that has no protected work history; normal APIs expose no
-- audit deletion operation.
CREATE OR REPLACE FUNCTION snowops_prevent_audit_event_update()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'SnowOps audit events are append-only';
END;
$$;

DROP TRIGGER IF EXISTS trg_audit_events_append_only ON audit_events;
CREATE TRIGGER trg_audit_events_append_only
BEFORE UPDATE ON audit_events
FOR EACH ROW EXECUTE FUNCTION snowops_prevent_audit_event_update();

CREATE INDEX IF NOT EXISTS idx_work_sessions_contractor_created
    ON work_sessions(contractor_id, created_at DESC)
    WHERE contractor_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_audit_events_settlement_created
    ON audit_events(settlement_id, created_at DESC)
    WHERE settlement_id IS NOT NULL;
