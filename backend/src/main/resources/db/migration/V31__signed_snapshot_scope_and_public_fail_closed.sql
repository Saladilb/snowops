-- v16: signed report documents must stay scoped to the report/session/revision
-- that references them. New publications may no longer use mutable legacy JSON.

CREATE OR REPLACE FUNCTION snowops_guard_report_snapshot_link()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    snapshot_session_id uuid;
    snapshot_revision integer;
BEGIN
    IF NEW.status = 'PUBLISHED' AND NEW.report_snapshot_id IS NULL THEN
        RAISE EXCEPTION 'New published SnowOps reports require a shared signed snapshot';
    END IF;

    IF NEW.report_snapshot_id IS NULL THEN
        RETURN NEW;
    END IF;

    SELECT work_session_id, revision
      INTO snapshot_session_id, snapshot_revision
      FROM report_snapshots
     WHERE id = NEW.report_snapshot_id;

    IF NOT FOUND
       OR snapshot_session_id IS DISTINCT FROM NEW.work_session_id
       OR snapshot_revision IS DISTINCT FROM NEW.revision THEN
        RAISE EXCEPTION 'SnowOps report snapshot belongs to another session or revision';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_reports_snapshot_scope ON reports;
CREATE TRIGGER trg_reports_snapshot_scope
BEFORE INSERT OR UPDATE OF status, work_session_id, revision, report_snapshot_id ON reports
FOR EACH ROW EXECUTE FUNCTION snowops_guard_report_snapshot_link();

CREATE OR REPLACE FUNCTION snowops_guard_report_snapshot_chain()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    previous_session_id uuid;
    previous_revision integer;
BEGIN
    IF NEW.revision = 1 AND NEW.previous_snapshot_id IS NOT NULL THEN
        RAISE EXCEPTION 'First SnowOps snapshot revision cannot reference a predecessor';
    END IF;

    IF NEW.previous_snapshot_id IS NULL THEN
        -- revision > 1 may be the first shared snapshot after a legacy SHA-only
        -- report. Subsequent shared revisions always carry previous_snapshot_id.
        RETURN NEW;
    END IF;

    SELECT work_session_id, revision
      INTO previous_session_id, previous_revision
      FROM report_snapshots
     WHERE id = NEW.previous_snapshot_id;

    IF NOT FOUND
       OR previous_session_id IS DISTINCT FROM NEW.work_session_id
       OR previous_revision IS DISTINCT FROM NEW.revision - 1 THEN
        RAISE EXCEPTION 'SnowOps report snapshot revision chain is inconsistent';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_report_snapshots_scope_chain ON report_snapshots;
CREATE TRIGGER trg_report_snapshots_scope_chain
BEFORE INSERT ON report_snapshots
FOR EACH ROW EXECUTE FUNCTION snowops_guard_report_snapshot_chain();
