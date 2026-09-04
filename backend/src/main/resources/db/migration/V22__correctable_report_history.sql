DROP INDEX IF EXISTS uk_reports_current_type;
CREATE UNIQUE INDEX uk_reports_current_type ON reports(work_session_id, type)
    WHERE status = 'PUBLISHED' AND replaced_by_report_id IS NULL AND revoked_at IS NULL;

ALTER TABLE reports DROP CONSTRAINT IF EXISTS reports_replaced_by_report_id_fkey;
ALTER TABLE reports ADD CONSTRAINT reports_replaced_by_report_id_fkey
    FOREIGN KEY (replaced_by_report_id) REFERENCES reports(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED;

CREATE OR REPLACE FUNCTION snowops_prevent_published_report_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'PUBLISHED' THEN
        IF TG_OP = 'DELETE' THEN
            RAISE EXCEPTION 'Published SnowOps report is immutable';
        END IF;
        -- The immutable payload cannot change. A published row may only be marked
        -- REPLACED/REVOKED and linked to a successor; the old snapshot remains available.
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
        IF NEW.status NOT IN ('PUBLISHED', 'REPLACED', 'REVOKED') THEN
            RAISE EXCEPTION 'Published SnowOps report can only be replaced or revoked';
        END IF;
        IF NEW.status = 'REPLACED' AND NEW.correction_reason IS NULL THEN
            RAISE EXCEPTION 'Replacement reason is required';
        END IF;
        IF NEW.status = 'REVOKED' AND (NEW.revoked_at IS NULL OR NEW.revoked_by IS NULL OR NEW.correction_reason IS NULL) THEN
            RAISE EXCEPTION 'Revocation metadata is required';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_reports_immutable_after_publish ON reports;
CREATE TRIGGER trg_reports_immutable_after_publish
BEFORE UPDATE OR DELETE ON reports FOR EACH ROW EXECUTE FUNCTION snowops_prevent_published_report_mutation();
