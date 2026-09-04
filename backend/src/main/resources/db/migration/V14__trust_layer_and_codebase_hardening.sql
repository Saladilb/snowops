ALTER TABLE reports
    ADD COLUMN snapshot_json text,
    ADD COLUMN snapshot_sha256 varchar(64),
    ADD COLUMN snapshot_version integer,
    ADD COLUMN published_by varchar(120);

ALTER TABLE segment_coverages
    ADD COLUMN coverage_method varchar(40) NOT NULL DEFAULT 'GPS_PROXIMITY',
    ADD COLUMN confidence_reason varchar(1000),
    ADD COLUMN matched_distance_meters double precision NOT NULL DEFAULT 0,
    ADD COLUMN matched_duration_seconds bigint NOT NULL DEFAULT 0,
    ADD COLUMN low_accuracy_points_count integer NOT NULL DEFAULT 0,
    ADD COLUMN gps_gap_count integer NOT NULL DEFAULT 0;

UPDATE segment_coverages SET coverage_method = CASE WHEN manual_override THEN 'MANUAL_OVERRIDE' ELSE 'GPS_PROXIMITY' END;

ALTER TABLE cost_calculations ADD COLUMN adjustment_reason varchar(2000);

ALTER TABLE user_memberships ADD COLUMN contractor_id uuid REFERENCES contractors(id) ON DELETE CASCADE;
ALTER TABLE user_memberships DROP CONSTRAINT IF EXISTS chk_user_membership_scope;
ALTER TABLE user_memberships ADD CONSTRAINT chk_user_membership_scope CHECK (
    (role = 'SYSTEM_ADMIN' AND organization_id IS NULL AND settlement_id IS NULL AND contractor_id IS NULL)
    OR (role = 'CONTRACTOR' AND contractor_id IS NOT NULL)
    OR (role NOT IN ('SYSTEM_ADMIN', 'CONTRACTOR') AND (organization_id IS NOT NULL OR settlement_id IS NOT NULL))
);
CREATE INDEX idx_user_memberships_contractor ON user_memberships(contractor_id, active);


CREATE UNIQUE INDEX uk_user_memberships_active_scope
    ON user_memberships (
        user_id, role,
        COALESCE(organization_id, '00000000-0000-0000-0000-000000000000'::uuid),
        COALESCE(settlement_id, '00000000-0000-0000-0000-000000000000'::uuid),
        COALESCE(contractor_id, '00000000-0000-0000-0000-000000000000'::uuid)
    ) WHERE active = true;

CREATE OR REPLACE FUNCTION snowops_prevent_published_report_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'PUBLISHED' AND (
        NEW.status IS DISTINCT FROM OLD.status OR
        NEW.snapshot_json IS DISTINCT FROM OLD.snapshot_json OR
        NEW.snapshot_sha256 IS DISTINCT FROM OLD.snapshot_sha256 OR
        NEW.snapshot_version IS DISTINCT FROM OLD.snapshot_version OR
        NEW.published_at IS DISTINCT FROM OLD.published_at OR
        NEW.published_by IS DISTINCT FROM OLD.published_by OR
        NEW.summary IS DISTINCT FROM OLD.summary OR
        NEW.title IS DISTINCT FROM OLD.title
    ) THEN
        RAISE EXCEPTION 'Published SnowOps report is immutable';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_reports_immutable_after_publish
BEFORE UPDATE ON reports
FOR EACH ROW EXECUTE FUNCTION snowops_prevent_published_report_mutation();
