-- Tighten role scopes. A membership has exactly one type of scope.
ALTER TABLE user_memberships DROP CONSTRAINT IF EXISTS chk_user_membership_scope;
ALTER TABLE user_memberships ADD CONSTRAINT chk_user_membership_scope CHECK (
    (role = 'SYSTEM_ADMIN' AND organization_id IS NULL AND settlement_id IS NULL AND contractor_id IS NULL)
    OR (role = 'ORG_ADMIN' AND organization_id IS NOT NULL AND settlement_id IS NULL AND contractor_id IS NULL)
    OR (role IN ('SETTLEMENT_ADMIN', 'SETTLEMENT_VIEWER') AND organization_id IS NULL AND settlement_id IS NOT NULL AND contractor_id IS NULL)
    OR (role = 'CONTRACTOR' AND organization_id IS NULL AND settlement_id IS NULL AND contractor_id IS NOT NULL)
);

ALTER TABLE cost_calculations DROP CONSTRAINT IF EXISTS chk_cost_adjustment_reason;
ALTER TABLE cost_calculations ADD CONSTRAINT chk_cost_adjustment_reason CHECK (
    approval_status <> 'ADJUSTED'
    OR (approved_amount_kopecks IS NOT NULL AND adjustment_reason IS NOT NULL AND btrim(adjustment_reason) <> '')
);

ALTER TABLE reports DROP CONSTRAINT IF EXISTS chk_published_report_snapshot;
ALTER TABLE reports ADD CONSTRAINT chk_published_report_snapshot CHECK (
    status <> 'PUBLISHED'
    OR (published_at IS NOT NULL AND snapshot_json IS NOT NULL AND snapshot_sha256 IS NOT NULL
        AND snapshot_version IS NOT NULL AND published_by IS NOT NULL)
) NOT VALID;

CREATE INDEX IF NOT EXISTS idx_reports_published_at ON reports(published_at DESC) WHERE status = 'PUBLISHED';

CREATE OR REPLACE FUNCTION snowops_prevent_published_session_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'PUBLISHED' AND ROW(
        NEW.settlement_id, NEW.weather_event_id, NEW.cleaning_plan_id, NEW.contractor_id, NEW.vehicle_id,
        NEW.driver_name, NEW.status, NEW.reason, NEW.started_at, NEW.ended_at, NEW.hourly_rate_kopecks,
        NEW.min_billable_minutes, NEW.planned_comment, NEW.driver_comment, NEW.admin_comment, NEW.public_comment,
        NEW.billing_mode, NEW.fixed_fee_kopecks, NEW.rounding_minutes
    ) IS DISTINCT FROM ROW(
        OLD.settlement_id, OLD.weather_event_id, OLD.cleaning_plan_id, OLD.contractor_id, OLD.vehicle_id,
        OLD.driver_name, OLD.status, OLD.reason, OLD.started_at, OLD.ended_at, OLD.hourly_rate_kopecks,
        OLD.min_billable_minutes, OLD.planned_comment, OLD.driver_comment, OLD.admin_comment, OLD.public_comment,
        OLD.billing_mode, OLD.fixed_fee_kopecks, OLD.rounding_minutes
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

CREATE OR REPLACE FUNCTION snowops_prevent_published_child_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    parent_status varchar(40);
    parent_id uuid;
BEGIN
    IF TG_OP = 'DELETE' THEN
        parent_id := OLD.work_session_id;
    ELSE
        parent_id := NEW.work_session_id;
    END IF;
    SELECT status INTO parent_status FROM work_sessions WHERE id = parent_id;
    IF parent_status = 'PUBLISHED' THEN
        RAISE EXCEPTION 'Published SnowOps financial and coverage history is immutable';
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_segment_coverages_immutable_after_publish ON segment_coverages;
CREATE TRIGGER trg_segment_coverages_immutable_after_publish
BEFORE INSERT OR UPDATE OR DELETE ON segment_coverages
FOR EACH ROW EXECUTE FUNCTION snowops_prevent_published_child_mutation();

DROP TRIGGER IF EXISTS trg_cost_calculations_immutable_after_publish ON cost_calculations;
CREATE TRIGGER trg_cost_calculations_immutable_after_publish
BEFORE INSERT OR UPDATE OR DELETE ON cost_calculations
FOR EACH ROW EXECUTE FUNCTION snowops_prevent_published_child_mutation();

CREATE OR REPLACE FUNCTION snowops_prevent_published_report_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'PUBLISHED' THEN
        IF TG_OP = 'DELETE' THEN
            RAISE EXCEPTION 'Published SnowOps report is immutable';
        END IF;
        IF NEW.status IS DISTINCT FROM OLD.status OR
           NEW.snapshot_json IS DISTINCT FROM OLD.snapshot_json OR
           NEW.snapshot_sha256 IS DISTINCT FROM OLD.snapshot_sha256 OR
           NEW.snapshot_version IS DISTINCT FROM OLD.snapshot_version OR
           NEW.published_at IS DISTINCT FROM OLD.published_at OR
           NEW.published_by IS DISTINCT FROM OLD.published_by OR
           NEW.summary IS DISTINCT FROM OLD.summary OR
           NEW.title IS DISTINCT FROM OLD.title THEN
            RAISE EXCEPTION 'Published SnowOps report is immutable';
        END IF;
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_reports_immutable_after_publish ON reports;
CREATE TRIGGER trg_reports_immutable_after_publish
BEFORE UPDATE OR DELETE ON reports
FOR EACH ROW EXECUTE FUNCTION snowops_prevent_published_report_mutation();
