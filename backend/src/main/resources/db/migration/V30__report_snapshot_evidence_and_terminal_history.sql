-- v14: terminal report history is immutable, while explicitly audited lifecycle
-- transitions remain possible. Shared signed snapshots are append-only.

-- V18's predicate did not include report status, so a REPLACED row with a
-- not-yet-filled back-reference still occupied the "current report" slot.
-- Corrections are created in two flushes; only DRAFT/PUBLISHED rows occupy the
-- active slot. Terminal historical rows do not.
DROP INDEX IF EXISTS uk_reports_current_type;
CREATE UNIQUE INDEX uk_reports_current_type ON reports(work_session_id, type)
    WHERE status IN ('DRAFT', 'PUBLISHED') AND replaced_by_report_id IS NULL AND revoked_at IS NULL;

CREATE OR REPLACE FUNCTION snowops_guard_report_history()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.status <> 'DRAFT' THEN
            RAISE EXCEPTION 'Published SnowOps report history cannot be deleted';
        END IF;
        RETURN OLD;
    END IF;

    -- The document payload never changes after initial publication. Lifecycle
    -- metadata is handled separately below.
    IF OLD.status <> 'DRAFT' AND ROW(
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

    IF OLD.status = 'PUBLISHED' THEN
        IF NEW.status = 'PUBLISHED' THEN
            IF ROW(NEW.replaced_by_report_id, NEW.correction_reason, NEW.revoked_at, NEW.revoked_by,
                   NEW.archived_at, NEW.archive_reason)
               IS DISTINCT FROM
               ROW(OLD.replaced_by_report_id, OLD.correction_reason, OLD.revoked_at, OLD.revoked_by,
                   OLD.archived_at, OLD.archive_reason) THEN
                RAISE EXCEPTION 'Published SnowOps lifecycle metadata cannot change without a lifecycle transition';
            END IF;
        ELSIF NEW.status = 'REPLACED' THEN
            IF NEW.correction_reason IS NULL OR btrim(NEW.correction_reason) = '' THEN
                RAISE EXCEPTION 'Replacement reason is required';
            END IF;
            IF NEW.revoked_at IS NOT NULL OR NEW.archived_at IS NOT NULL THEN
                RAISE EXCEPTION 'A replaced report cannot be revoked or archived in the same transition';
            END IF;
        ELSIF NEW.status = 'REVOKED' THEN
            IF NEW.revoked_at IS NULL OR NEW.revoked_by IS NULL OR btrim(NEW.revoked_by) = ''
               OR NEW.correction_reason IS NULL OR btrim(NEW.correction_reason) = '' THEN
                RAISE EXCEPTION 'Revocation metadata is required';
            END IF;
            IF NEW.replaced_by_report_id IS NOT NULL THEN
                RAISE EXCEPTION 'A revoked report cannot also be replaced';
            END IF;
        ELSIF NEW.status = 'ARCHIVED' THEN
            IF NEW.archived_at IS NULL OR NEW.archive_reason IS NULL OR btrim(NEW.archive_reason) = '' THEN
                RAISE EXCEPTION 'Archive metadata is required';
            END IF;
            IF NEW.replaced_by_report_id IS NOT NULL OR NEW.revoked_at IS NOT NULL THEN
                RAISE EXCEPTION 'An archived report cannot also be replaced or revoked';
            END IF;
        ELSE
            RAISE EXCEPTION 'Published SnowOps report can only be replaced, revoked or archived';
        END IF;
        RETURN NEW;
    END IF;

    -- The replacement row is inserted after the old PUBLISHED row releases
    -- the unique-current slot. Allow exactly one follow-up update that fills
    -- the back-reference; a deferred constraint below requires it at commit.
    IF OLD.status = 'REPLACED' AND OLD.replaced_by_report_id IS NULL
       AND NEW.status = 'REPLACED' AND NEW.replaced_by_report_id IS NOT NULL
       AND ROW(NEW.correction_reason, NEW.revoked_at, NEW.revoked_by, NEW.archived_at, NEW.archive_reason)
           IS NOT DISTINCT FROM
           ROW(OLD.correction_reason, OLD.revoked_at, OLD.revoked_by, OLD.archived_at, OLD.archive_reason) THEN
        RETURN NEW;
    END IF;

    -- Archived public history may still require an emergency/legal revocation.
    IF OLD.status = 'ARCHIVED' AND NEW.status = 'REVOKED' THEN
        IF NEW.revoked_at IS NULL OR NEW.revoked_by IS NULL OR btrim(NEW.revoked_by) = ''
           OR NEW.correction_reason IS NULL OR btrim(NEW.correction_reason) = '' THEN
            RAISE EXCEPTION 'Revocation metadata is required';
        END IF;
        RETURN NEW;
    END IF;

    -- Replaced, revoked and archived rows are terminal apart from the explicit
    -- archived -> revoked transition above.
    IF OLD.status IN ('REPLACED', 'REVOKED', 'ARCHIVED') AND ROW(
        NEW.status, NEW.replaced_by_report_id, NEW.correction_reason,
        NEW.revoked_at, NEW.revoked_by, NEW.archived_at, NEW.archive_reason
    ) IS DISTINCT FROM ROW(
        OLD.status, OLD.replaced_by_report_id, OLD.correction_reason,
        OLD.revoked_at, OLD.revoked_by, OLD.archived_at, OLD.archive_reason
    ) THEN
        RAISE EXCEPTION 'Terminal SnowOps report history is immutable';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_reports_immutable_after_publish ON reports;
CREATE TRIGGER trg_reports_immutable_after_publish
BEFORE UPDATE OR DELETE ON reports
FOR EACH ROW EXECUTE FUNCTION snowops_guard_report_history();

CREATE OR REPLACE FUNCTION snowops_require_replacement_link_at_commit()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    current_report reports%ROWTYPE;
    replacement reports%ROWTYPE;
BEGIN
    SELECT * INTO current_report FROM reports WHERE id = NEW.id;
    IF NOT FOUND OR current_report.status <> 'REPLACED' THEN
        RETURN NULL;
    END IF;
    IF current_report.replaced_by_report_id IS NULL THEN
        RAISE EXCEPTION 'Replaced SnowOps report must reference its replacement before commit';
    END IF;
    SELECT * INTO replacement FROM reports WHERE id = current_report.replaced_by_report_id;
    IF NOT FOUND
       OR replacement.work_session_id <> current_report.work_session_id
       OR replacement.type <> current_report.type
       OR replacement.revision <= current_report.revision
       OR replacement.supersedes_report_id IS DISTINCT FROM current_report.id THEN
        RAISE EXCEPTION 'Replacement report link is inconsistent';
    END IF;
    RETURN NULL;
END;
$$;

DROP TRIGGER IF EXISTS trg_reports_require_replacement_link ON reports;
CREATE CONSTRAINT TRIGGER trg_reports_require_replacement_link
AFTER INSERT OR UPDATE ON reports
DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW EXECUTE FUNCTION snowops_require_replacement_link_at_commit();

CREATE OR REPLACE FUNCTION snowops_prevent_report_snapshot_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Signed SnowOps report snapshots are append-only';
END;
$$;

DROP TRIGGER IF EXISTS trg_report_snapshots_append_only ON report_snapshots;
CREATE TRIGGER trg_report_snapshots_append_only
BEFORE UPDATE OR DELETE ON report_snapshots
FOR EACH ROW EXECUTE FUNCTION snowops_prevent_report_snapshot_mutation();

CREATE OR REPLACE FUNCTION snowops_guard_published_evidence_payload()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    protected boolean;
    source_session_id uuid;
    destination_session_id uuid;
BEGIN
    source_session_id := CASE WHEN TG_OP = 'INSERT' THEN NEW.work_session_id ELSE OLD.work_session_id END;
    destination_session_id := CASE WHEN TG_OP = 'DELETE' THEN source_session_id ELSE NEW.work_session_id END;
    SELECT EXISTS (
        SELECT 1 FROM report_snapshots snapshot
        WHERE snapshot.work_session_id IN (source_session_id, destination_session_id)
    ) OR EXISTS (
        SELECT 1 FROM reports report
        WHERE report.work_session_id IN (source_session_id, destination_session_id) AND report.status <> 'DRAFT'
    ) OR EXISTS (
        SELECT 1 FROM work_sessions session
        WHERE session.id IN (source_session_id, destination_session_id) AND session.status = 'PUBLISHED'
    ) INTO protected;

    IF NOT protected THEN
        IF TG_OP = 'DELETE' THEN
            RETURN OLD;
        END IF;
        RETURN NEW;
    END IF;

    IF TG_OP = 'INSERT' THEN
        RAISE EXCEPTION 'Evidence cannot be added after SnowOps report publication; create a corrected report from evidence uploaded before review';
    END IF;

    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Evidence included in published SnowOps history cannot be deleted';
    END IF;

    IF ROW(
        NEW.work_session_id, NEW.road_segment_id, NEW.vehicle_id, NEW.media_type,
        NEW.capture_source, NEW.captured_at, NEW.position, NEW.accuracy_m,
        NEW.duration_seconds, NEW.mime_type, NEW.size_bytes, NEW.storage_key,
        NEW.sha256, NEW.storage_object_id
    ) IS DISTINCT FROM ROW(
        OLD.work_session_id, OLD.road_segment_id, OLD.vehicle_id, OLD.media_type,
        OLD.capture_source, OLD.captured_at, OLD.position, OLD.accuracy_m,
        OLD.duration_seconds, OLD.mime_type, OLD.size_bytes, OLD.storage_key,
        OLD.sha256, OLD.storage_object_id
    ) THEN
        RAISE EXCEPTION 'Published SnowOps evidence payload is immutable; use moderation or retention fields only';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_evidence_payload_immutable_after_publish ON evidence_media;
CREATE TRIGGER trg_evidence_payload_immutable_after_publish
BEFORE INSERT OR UPDATE OR DELETE ON evidence_media
FOR EACH ROW EXECUTE FUNCTION snowops_guard_published_evidence_payload();

CREATE OR REPLACE FUNCTION snowops_guard_published_storage_identity()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM evidence_media evidence
        WHERE evidence.storage_object_id = OLD.id
          AND (
              EXISTS (SELECT 1 FROM report_snapshots snapshot
                      WHERE snapshot.work_session_id = evidence.work_session_id)
              OR EXISTS (SELECT 1 FROM reports report
                         WHERE report.work_session_id = evidence.work_session_id
                           AND report.status <> 'DRAFT')
          )
    ) AND ROW(NEW.storage_key, NEW.storage_backend, NEW.expected_sha256, NEW.expected_size_bytes)
        IS DISTINCT FROM ROW(OLD.storage_key, OLD.storage_backend, OLD.expected_sha256, OLD.expected_size_bytes) THEN
        RAISE EXCEPTION 'Storage identity for published SnowOps evidence is immutable';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_storage_identity_immutable_after_publish ON media_storage_objects;
CREATE TRIGGER trg_storage_identity_immutable_after_publish
BEFORE UPDATE ON media_storage_objects
FOR EACH ROW EXECUTE FUNCTION snowops_guard_published_storage_identity();
