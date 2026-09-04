ALTER TABLE reports
    ADD COLUMN archived_at timestamptz,
    ADD COLUMN archive_reason varchar(1000);

CREATE INDEX idx_reports_retention ON reports(status, published_at)
    WHERE status = 'PUBLISHED' AND type = 'PUBLIC';

CREATE OR REPLACE FUNCTION snowops_prevent_published_report_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'PUBLISHED' THEN
        IF TG_OP = 'DELETE' THEN
            RAISE EXCEPTION 'Published SnowOps report is immutable';
        END IF;
        IF ROW(
            NEW.work_session_id, NEW.type, NEW.title, NEW.summary, NEW.public_url,
            NEW.generated_at, NEW.published_at, NEW.disclaimer, NEW.snapshot_json,
            NEW.snapshot_sha256, NEW.snapshot_version, NEW.published_by,
            NEW.report_snapshot_id, NEW.revision, NEW.supersedes_report_id
        ) IS DISTINCT FROM ROW(
            OLD.work_session_id, OLD.type, OLD.title, OLD.summary, OLD.public_url,
            OLD.generated_at, OLD.published_at, OLD.disclaimer, OLD.snapshot_json,
            OLD.snapshot_sha256, OLD.snapshot_version, OLD.published_by,
            OLD.report_snapshot_id, OLD.revision, OLD.supersedes_report_id
        ) THEN
            RAISE EXCEPTION 'Published SnowOps report payload is immutable; create a corrected revision';
        END IF;
        IF NEW.status NOT IN ('PUBLISHED', 'REPLACED', 'REVOKED', 'ARCHIVED') THEN
            RAISE EXCEPTION 'Published SnowOps report can only be replaced, revoked or archived';
        END IF;
        IF NEW.status = 'REPLACED' AND NEW.correction_reason IS NULL THEN
            RAISE EXCEPTION 'Replacement reason is required';
        END IF;
        IF NEW.status = 'REVOKED' AND (NEW.revoked_at IS NULL OR NEW.revoked_by IS NULL OR NEW.correction_reason IS NULL) THEN
            RAISE EXCEPTION 'Revocation metadata is required';
        END IF;
        IF NEW.status = 'ARCHIVED' AND (NEW.archived_at IS NULL OR NEW.archive_reason IS NULL) THEN
            RAISE EXCEPTION 'Archive metadata is required';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_reports_immutable_after_publish ON reports;
CREATE TRIGGER trg_reports_immutable_after_publish
BEFORE UPDATE OR DELETE ON reports FOR EACH ROW EXECUTE FUNCTION snowops_prevent_published_report_mutation();
