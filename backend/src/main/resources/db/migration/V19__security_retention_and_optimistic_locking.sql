-- Session revocation, brute-force state, optimistic locking and strict historical retention.

ALTER TABLE user_accounts
    ADD COLUMN security_version bigint NOT NULL DEFAULT 1,
    ADD COLUMN failed_login_count integer NOT NULL DEFAULT 0,
    ADD COLUMN failed_login_window_started_at timestamptz,
    ADD COLUMN locked_until timestamptz,
    ADD COLUMN last_login_at timestamptz,
    ADD COLUMN version bigint NOT NULL DEFAULT 0;
ALTER TABLE user_accounts ADD CONSTRAINT chk_user_security_version CHECK (security_version > 0);
ALTER TABLE user_accounts ADD CONSTRAINT chk_user_failed_logins CHECK (failed_login_count >= 0);

ALTER TABLE organizations ADD COLUMN version bigint NOT NULL DEFAULT 0;
ALTER TABLE settlements ADD COLUMN version bigint NOT NULL DEFAULT 0;
ALTER TABLE road_segments ADD COLUMN version bigint NOT NULL DEFAULT 0;
ALTER TABLE contractors ADD COLUMN version bigint NOT NULL DEFAULT 0;
ALTER TABLE vehicles ADD COLUMN version bigint NOT NULL DEFAULT 0;
ALTER TABLE weather_events ADD COLUMN version bigint NOT NULL DEFAULT 0;
ALTER TABLE cleaning_plans ADD COLUMN version bigint NOT NULL DEFAULT 0;
ALTER TABLE cleaning_plan_segments ADD COLUMN version bigint NOT NULL DEFAULT 0;
ALTER TABLE user_memberships ADD COLUMN version bigint NOT NULL DEFAULT 0;

-- Published history cannot be erased through parent cascades.
ALTER TABLE reports DROP CONSTRAINT IF EXISTS reports_work_session_id_fkey;
ALTER TABLE reports ADD CONSTRAINT reports_work_session_id_fkey
    FOREIGN KEY (work_session_id) REFERENCES work_sessions(id) ON DELETE RESTRICT;
ALTER TABLE cost_calculations DROP CONSTRAINT IF EXISTS cost_calculations_work_session_id_fkey;
ALTER TABLE cost_calculations ADD CONSTRAINT cost_calculations_work_session_id_fkey
    FOREIGN KEY (work_session_id) REFERENCES work_sessions(id) ON DELETE RESTRICT;
ALTER TABLE segment_coverages DROP CONSTRAINT IF EXISTS segment_coverages_work_session_id_fkey;
ALTER TABLE segment_coverages ADD CONSTRAINT segment_coverages_work_session_id_fkey
    FOREIGN KEY (work_session_id) REFERENCES work_sessions(id) ON DELETE RESTRICT;
ALTER TABLE audit_events DROP CONSTRAINT IF EXISTS audit_events_work_session_id_fkey;
ALTER TABLE audit_events ADD CONSTRAINT audit_events_work_session_id_fkey
    FOREIGN KEY (work_session_id) REFERENCES work_sessions(id) ON DELETE RESTRICT;
ALTER TABLE audit_events DROP CONSTRAINT IF EXISTS audit_events_settlement_id_fkey;
ALTER TABLE audit_events ADD CONSTRAINT audit_events_settlement_id_fkey
    FOREIGN KEY (settlement_id) REFERENCES settlements(id) ON DELETE RESTRICT;

CREATE OR REPLACE FUNCTION snowops_block_published_session_delete()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'PUBLISHED' OR EXISTS (
        SELECT 1 FROM reports r WHERE r.work_session_id = OLD.id AND r.status = 'PUBLISHED'
    ) THEN
        RAISE EXCEPTION 'Published SnowOps work session cannot be deleted; archive or correct it instead';
    END IF;
    RETURN OLD;
END;
$$;
DROP TRIGGER IF EXISTS trg_work_sessions_block_published_delete ON work_sessions;
CREATE TRIGGER trg_work_sessions_block_published_delete
BEFORE DELETE ON work_sessions FOR EACH ROW EXECUTE FUNCTION snowops_block_published_session_delete();

CREATE OR REPLACE FUNCTION snowops_prevent_published_child_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    old_parent_status varchar(40);
    new_parent_status varchar(40);
BEGIN
    IF TG_OP <> 'INSERT' THEN
        SELECT status INTO old_parent_status FROM work_sessions WHERE id = OLD.work_session_id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        SELECT status INTO new_parent_status FROM work_sessions WHERE id = NEW.work_session_id;
    END IF;
    IF old_parent_status = 'PUBLISHED' OR new_parent_status = 'PUBLISHED' THEN
        RAISE EXCEPTION 'Published SnowOps financial and coverage history is immutable';
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION snowops_prevent_published_report_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'PUBLISHED' THEN
        IF TG_OP = 'DELETE' THEN
            RAISE EXCEPTION 'Published SnowOps report is immutable';
        END IF;
        IF ROW(
            NEW.work_session_id, NEW.type, NEW.status, NEW.title, NEW.summary, NEW.public_url,
            NEW.generated_at, NEW.published_at, NEW.disclaimer, NEW.snapshot_json,
            NEW.snapshot_sha256, NEW.snapshot_version, NEW.published_by,
            NEW.report_snapshot_id, NEW.revision, NEW.supersedes_report_id,
            NEW.correction_reason, NEW.revoked_at, NEW.revoked_by
        ) IS DISTINCT FROM ROW(
            OLD.work_session_id, OLD.type, OLD.status, OLD.title, OLD.summary, OLD.public_url,
            OLD.generated_at, OLD.published_at, OLD.disclaimer, OLD.snapshot_json,
            OLD.snapshot_sha256, OLD.snapshot_version, OLD.published_by,
            OLD.report_snapshot_id, OLD.revision, OLD.supersedes_report_id,
            OLD.correction_reason, OLD.revoked_at, OLD.revoked_by
        ) THEN
            -- Only the replacement pointer may be set after publication.
            IF ROW(NEW.replaced_by_report_id) IS DISTINCT FROM ROW(OLD.replaced_by_report_id)
               AND ROW(
                    NEW.work_session_id, NEW.type, NEW.status, NEW.title, NEW.summary, NEW.public_url,
                    NEW.generated_at, NEW.published_at, NEW.disclaimer, NEW.snapshot_json,
                    NEW.snapshot_sha256, NEW.snapshot_version, NEW.published_by,
                    NEW.report_snapshot_id, NEW.revision, NEW.supersedes_report_id,
                    NEW.correction_reason, NEW.revoked_at, NEW.revoked_by
               ) IS NOT DISTINCT FROM ROW(
                    OLD.work_session_id, OLD.type, OLD.status, OLD.title, OLD.summary, OLD.public_url,
                    OLD.generated_at, OLD.published_at, OLD.disclaimer, OLD.snapshot_json,
                    OLD.snapshot_sha256, OLD.snapshot_version, OLD.published_by,
                    OLD.report_snapshot_id, OLD.revision, OLD.supersedes_report_id,
                    OLD.correction_reason, OLD.revoked_at, OLD.revoked_by
               ) THEN
                RETURN NEW;
            END IF;
            RAISE EXCEPTION 'Published SnowOps report is immutable; create a corrected revision';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
DROP TRIGGER IF EXISTS trg_reports_immutable_after_publish ON reports;
CREATE TRIGGER trg_reports_immutable_after_publish
BEFORE UPDATE OR DELETE ON reports FOR EACH ROW EXECUTE FUNCTION snowops_prevent_published_report_mutation();

CREATE OR REPLACE FUNCTION snowops_prevent_audit_event_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'SnowOps audit events are append-only';
END;
$$;
DROP TRIGGER IF EXISTS trg_audit_events_append_only ON audit_events;
CREATE TRIGGER trg_audit_events_append_only
BEFORE UPDATE OR DELETE ON audit_events FOR EACH ROW EXECUTE FUNCTION snowops_prevent_audit_event_mutation();

ALTER TABLE settlements ADD COLUMN archived_at timestamptz;
ALTER TABLE road_segments ADD COLUMN archived_at timestamptz;
ALTER TABLE contractors ADD COLUMN archived_at timestamptz;
ALTER TABLE vehicles ADD COLUMN archived_at timestamptz;
