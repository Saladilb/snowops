-- SnowOps v34: closed-season consistency, immutable amendments,
-- durable recovery re-import and explicit notification delivery lifecycle.

-- ---------------------------------------------------------------------------
-- Closed season amendments: the close snapshot is never rewritten.
-- ---------------------------------------------------------------------------
CREATE TABLE season_adjustments (
    id uuid PRIMARY KEY,
    season_budget_id uuid NOT NULL REFERENCES season_budgets(id) ON DELETE RESTRICT,
    category varchar(40) NOT NULL,
    amount_kopecks bigint NOT NULL,
    reason varchar(2000) NOT NULL,
    reference_text varchar(1000),
    reverses_adjustment_id uuid REFERENCES season_adjustments(id) ON DELETE RESTRICT,
    created_by varchar(255) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT chk_season_adjustment_category CHECK (category IN ('WORK','MATERIAL','OTHER')),
    CONSTRAINT chk_season_adjustment_non_zero CHECK (amount_kopecks <> 0),
    CONSTRAINT uk_season_adjustment_reversal UNIQUE(reverses_adjustment_id)
);
CREATE INDEX idx_season_adjustments_budget ON season_adjustments(season_budget_id, created_at, id);

CREATE OR REPLACE FUNCTION snowops_guard_season_adjustment()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE season_status varchar(40);
DECLARE original_amount bigint;
DECLARE original_season uuid;
DECLARE original_category varchar(40);
BEGIN
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'Season adjustments are immutable; add a compensating entry instead';
    END IF;
    SELECT status INTO season_status FROM season_budgets
    WHERE id = NEW.season_budget_id FOR SHARE;
    IF season_status IS NULL THEN RAISE EXCEPTION 'Season not found'; END IF;
    IF season_status <> 'CLOSED' THEN
        RAISE EXCEPTION 'Season adjustments require a closed season';
    END IF;
    IF NEW.reverses_adjustment_id IS NOT NULL THEN
        SELECT amount_kopecks, season_budget_id, category INTO original_amount, original_season, original_category
        FROM season_adjustments WHERE id = NEW.reverses_adjustment_id FOR SHARE;
        IF original_amount IS NULL OR original_season <> NEW.season_budget_id
           OR NEW.category <> original_category OR NEW.amount_kopecks <> -original_amount THEN
            RAISE EXCEPTION 'Invalid season adjustment reversal';
        END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_season_adjustment_immutable
BEFORE INSERT OR UPDATE OR DELETE ON season_adjustments
FOR EACH ROW EXECUTE FUNCTION snowops_guard_season_adjustment();

-- ---------------------------------------------------------------------------
-- One lock boundary for every mutation that can affect a season snapshot.
-- The SHARE lock serializes child mutations against season close (UPDATE lock).
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION snowops_lock_mutable_season(p_season_id uuid, p_insert boolean)
RETURNS void LANGUAGE plpgsql AS $$
DECLARE current_status varchar(40);
BEGIN
    SELECT status INTO current_status FROM season_budgets WHERE id = p_season_id FOR SHARE;
    IF current_status IS NULL THEN RAISE EXCEPTION 'Season not found'; END IF;
    IF p_insert AND current_status <> 'ACTIVE' THEN
        RAISE EXCEPTION 'New season data requires an active season';
    END IF;
    IF NOT p_insert AND current_status = 'CLOSED' THEN
        RAISE EXCEPTION 'Closed season data is immutable; use a season adjustment';
    END IF;
END $$;

CREATE OR REPLACE FUNCTION snowops_guard_operation_season_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE old_season_id uuid; DECLARE new_season_id uuid;
BEGIN
    IF TG_OP <> 'INSERT' THEN old_season_id := OLD.season_budget_id; END IF;
    IF TG_OP <> 'DELETE' THEN new_season_id := NEW.season_budget_id; END IF;
    IF old_season_id IS NOT NULL THEN PERFORM snowops_lock_mutable_season(old_season_id, false); END IF;
    IF new_season_id IS NOT NULL AND new_season_id IS DISTINCT FROM old_season_id THEN
        PERFORM snowops_lock_mutable_season(new_season_id, TG_OP = 'INSERT');
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END $$;

CREATE OR REPLACE FUNCTION snowops_operation_season(p_operation_id uuid)
RETURNS uuid LANGUAGE sql STABLE AS $$
    SELECT season_budget_id FROM work_operations WHERE id = p_operation_id
$$;

CREATE OR REPLACE FUNCTION snowops_session_season(p_session_id uuid)
RETURNS uuid LANGUAGE sql STABLE AS $$
    SELECT operation.season_budget_id
    FROM work_sessions session
    JOIN work_operations operation ON operation.id = session.operation_id
    WHERE session.id = p_session_id
$$;

CREATE OR REPLACE FUNCTION snowops_guard_operation_child_season_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE old_season_id uuid; DECLARE new_season_id uuid;
BEGIN
    IF TG_OP <> 'INSERT' THEN old_season_id := snowops_operation_season(OLD.operation_id); END IF;
    IF TG_OP <> 'DELETE' THEN new_season_id := snowops_operation_season(NEW.operation_id); END IF;
    IF old_season_id IS NOT NULL THEN PERFORM snowops_lock_mutable_season(old_season_id, false); END IF;
    IF new_season_id IS NOT NULL AND new_season_id IS DISTINCT FROM old_season_id THEN
        PERFORM snowops_lock_mutable_season(new_season_id, TG_OP = 'INSERT');
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END $$;

CREATE OR REPLACE FUNCTION snowops_guard_session_season_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE old_season_id uuid; DECLARE new_season_id uuid;
BEGIN
    IF TG_OP <> 'INSERT' THEN old_season_id := snowops_operation_season(OLD.operation_id); END IF;
    IF TG_OP <> 'DELETE' THEN new_season_id := snowops_operation_season(NEW.operation_id); END IF;
    IF old_season_id IS NOT NULL THEN PERFORM snowops_lock_mutable_season(old_season_id, false); END IF;
    IF new_season_id IS NOT NULL AND new_season_id IS DISTINCT FROM old_season_id THEN
        PERFORM snowops_lock_mutable_season(new_season_id, TG_OP = 'INSERT');
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END $$;

CREATE OR REPLACE FUNCTION snowops_guard_session_child_season_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE old_season_id uuid; DECLARE new_season_id uuid;
BEGIN
    IF TG_OP <> 'INSERT' THEN old_season_id := snowops_session_season(OLD.work_session_id); END IF;
    IF TG_OP <> 'DELETE' THEN new_season_id := snowops_session_season(NEW.work_session_id); END IF;
    IF old_season_id IS NOT NULL THEN PERFORM snowops_lock_mutable_season(old_season_id, false); END IF;
    IF new_season_id IS NOT NULL AND new_season_id IS DISTINCT FROM old_season_id THEN
        PERFORM snowops_lock_mutable_season(new_season_id, TG_OP = 'INSERT');
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END $$;

CREATE TRIGGER trg_work_operation_season_guard
BEFORE INSERT OR UPDATE OR DELETE ON work_operations
FOR EACH ROW EXECUTE FUNCTION snowops_guard_operation_season_mutation();
CREATE TRIGGER trg_work_session_season_guard
BEFORE INSERT OR UPDATE OR DELETE ON work_sessions
FOR EACH ROW EXECUTE FUNCTION snowops_guard_session_season_mutation();

DO $$
DECLARE table_name text;
BEGIN
    FOREACH table_name IN ARRAY ARRAY['operation_materials','operation_incidents'] LOOP
        EXECUTE format('CREATE TRIGGER trg_%s_season_guard BEFORE INSERT OR UPDATE OR DELETE ON %I '
            'FOR EACH ROW EXECUTE FUNCTION snowops_guard_operation_child_season_mutation()', table_name, table_name);
    END LOOP;
    FOREACH table_name IN ARRAY ARRAY['cost_calculations','financial_disputes','segment_coverages',
                                      'work_session_road_scope','work_session_pauses'] LOOP
        EXECUTE format('CREATE TRIGGER trg_%s_season_guard BEFORE INSERT OR UPDATE OR DELETE ON %I '
            'FOR EACH ROW EXECUTE FUNCTION snowops_guard_session_child_season_mutation()', table_name, table_name);
    END LOOP;
END $$;

-- Evidence retention must continue after season close. Only the automatic transition
-- to EXPIRED is allowed; uploads, moderation and source metadata stay immutable.
CREATE OR REPLACE FUNCTION snowops_guard_evidence_season_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE season_id uuid; DECLARE current_status varchar(40);
BEGIN
    season_id := snowops_session_season(CASE WHEN TG_OP = 'DELETE' THEN OLD.work_session_id ELSE NEW.work_session_id END);
    IF TG_OP = 'UPDATE' AND OLD.status <> 'EXPIRED' AND NEW.status = 'EXPIRED'
       AND NEW.public_visible = false
       AND ROW(NEW.work_session_id, NEW.road_segment_id, NEW.vehicle_id, NEW.media_type, NEW.capture_source,
               NEW.captured_at, NEW.position, NEW.accuracy_m, NEW.duration_seconds, NEW.mime_type,
               NEW.size_bytes, NEW.storage_key, NEW.sha256, NEW.expires_at, NEW.storage_object_id)
           IS NOT DISTINCT FROM
           ROW(OLD.work_session_id, OLD.road_segment_id, OLD.vehicle_id, OLD.media_type, OLD.capture_source,
               OLD.captured_at, OLD.position, OLD.accuracy_m, OLD.duration_seconds, OLD.mime_type,
               OLD.size_bytes, OLD.storage_key, OLD.sha256, OLD.expires_at, OLD.storage_object_id) THEN
        SELECT status INTO current_status FROM season_budgets WHERE id = season_id FOR SHARE;
        IF current_status IS NULL THEN RAISE EXCEPTION 'Season not found'; END IF;
        RETURN NEW;
    END IF;
    PERFORM snowops_lock_mutable_season(season_id, TG_OP = 'INSERT');
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END $$;
CREATE TRIGGER trg_evidence_media_season_guard
BEFORE INSERT OR UPDATE OR DELETE ON evidence_media
FOR EACH ROW EXECUTE FUNCTION snowops_guard_evidence_season_mutation();

-- Archival is a visibility/retention transition and is allowed after close, but it still
-- takes the season SHARE lock so close sees either the published or archived report atomically.
CREATE OR REPLACE FUNCTION snowops_guard_report_season_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE row_data jsonb; DECLARE season_id uuid; DECLARE current_status varchar(40);
BEGIN
    row_data := CASE WHEN TG_OP = 'DELETE' THEN to_jsonb(OLD) ELSE to_jsonb(NEW) END;
    SELECT operation.season_budget_id INTO season_id
    FROM work_sessions session JOIN work_operations operation ON operation.id = session.operation_id
    WHERE session.id = (row_data ->> 'work_session_id')::uuid;
    IF TG_OP = 'UPDATE' AND OLD.status = 'PUBLISHED' AND NEW.status = 'ARCHIVED' THEN
        SELECT status INTO current_status FROM season_budgets WHERE id = season_id FOR SHARE;
        IF current_status IS NULL THEN RAISE EXCEPTION 'Season not found'; END IF;
        RETURN NEW;
    END IF;
    PERFORM snowops_lock_mutable_season(season_id, TG_OP = 'INSERT');
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END $$;
CREATE TRIGGER trg_reports_season_guard
BEFORE INSERT OR UPDATE OR DELETE ON reports
FOR EACH ROW EXECUTE FUNCTION snowops_guard_report_season_mutation();

-- ---------------------------------------------------------------------------
-- Recovery content revisions. A purged package may be restored explicitly,
-- while the original identity, digest, decision and audit history stay intact.
-- ---------------------------------------------------------------------------
ALTER TABLE recovery_packages
    ADD COLUMN content_revision integer NOT NULL DEFAULT 1,
    ADD COLUMN restored_at timestamptz,
    ADD COLUMN restored_by varchar(255);

DROP INDEX IF EXISTS idx_recovery_content_retention;
CREATE INDEX idx_recovery_content_retention
    ON recovery_packages(content_expires_at, legal_hold, purged_at, status)
    WHERE legal_hold = false AND purged_at IS NULL AND status <> 'QUARANTINED';

CREATE OR REPLACE FUNCTION snowops_guard_recovery_package()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND (
        NEW.settlement_id IS DISTINCT FROM OLD.settlement_id OR
        NEW.work_session_id IS DISTINCT FROM OLD.work_session_id OR
        NEW.schema_version IS DISTINCT FROM OLD.schema_version OR
        NEW.payload_sha256 IS DISTINCT FROM OLD.payload_sha256 OR
        NEW.payload_size_bytes IS DISTINCT FROM OLD.payload_size_bytes OR
        NEW.gps_points_count IS DISTINCT FROM OLD.gps_points_count OR
        NEW.media_items_count IS DISTINCT FROM OLD.media_items_count OR
        NEW.lifecycle_command_present IS DISTINCT FROM OLD.lifecycle_command_present OR
        NEW.exported_at IS DISTINCT FROM OLD.exported_at OR
        NEW.imported_by IS DISTINCT FROM OLD.imported_by OR
        NEW.payload_hmac_sha256 IS DISTINCT FROM OLD.payload_hmac_sha256 OR
        NEW.provenance IS DISTINCT FROM OLD.provenance OR
        NEW.created_at IS DISTINCT FROM OLD.created_at
    ) THEN RAISE EXCEPTION 'Recovery package source metadata is immutable'; END IF;

    IF TG_OP = 'UPDATE' AND OLD.status <> 'QUARANTINED' AND (
        NEW.status IS DISTINCT FROM OLD.status OR
        NEW.corrective_session_id IS DISTINCT FROM OLD.corrective_session_id OR
        NEW.decided_by IS DISTINCT FROM OLD.decided_by OR
        NEW.decided_at IS DISTINCT FROM OLD.decided_at OR
        NEW.decision_reason IS DISTINCT FROM OLD.decision_reason
    ) THEN RAISE EXCEPTION 'Recovery package decision is immutable'; END IF;

    IF TG_OP = 'UPDATE' AND OLD.purged_at IS NOT NULL THEN
        IF NEW.purged_at IS NULL THEN
            IF NEW.content_revision <> OLD.content_revision + 1 OR NEW.restored_at IS NULL OR NEW.restored_by IS NULL
               OR NEW.storage_object_id IS NULL OR NEW.storage_key IS NULL OR NEW.storage_backend IS NULL
               OR NEW.payload_ciphertext IS NOT NULL THEN
                RAISE EXCEPTION 'Invalid recovery content restoration';
            END IF;
        ELSIF ROW(NEW.purged_at, NEW.purged_by, NEW.purge_reason,
                  NEW.payload_ciphertext, NEW.storage_object_id, NEW.storage_key, NEW.storage_backend,
                  NEW.content_revision, NEW.restored_at, NEW.restored_by)
              IS DISTINCT FROM
              ROW(OLD.purged_at, OLD.purged_by, OLD.purge_reason,
                  OLD.payload_ciphertext, OLD.storage_object_id, OLD.storage_key, OLD.storage_backend,
                  OLD.content_revision, OLD.restored_at, OLD.restored_by) THEN
            RAISE EXCEPTION 'Purged recovery content cannot be changed except by an explicit re-import';
        END IF;
    END IF;
    RETURN NEW;
END $$;

-- ---------------------------------------------------------------------------
-- Explicit at-least-once notification lifecycle and retention metadata.
-- ---------------------------------------------------------------------------
ALTER TABLE notification_outbox
    ADD COLUMN target_version bigint,
    ADD COLUMN send_started_at timestamptz,
    ADD COLUMN payload_redacted_at timestamptz;

UPDATE notification_outbox outbox
SET target_version = target.version
FROM settlement_notification_targets target
WHERE outbox.target_id = target.id AND outbox.target_version IS NULL;

ALTER TABLE notification_events ADD COLUMN payload_redacted_at timestamptz;

DROP INDEX IF EXISTS idx_notification_outbox_pending;
DROP INDEX IF EXISTS idx_notification_outbox_claimable;
DROP INDEX IF EXISTS idx_notification_outbox_target_pending;
CREATE INDEX idx_notification_outbox_claimable
    ON notification_outbox(status, next_attempt_at, claimed_until)
    WHERE status IN ('PENDING','RETRY','SENDING');
CREATE INDEX idx_notification_outbox_target_pending
    ON notification_outbox(target_id, status, created_at)
    WHERE target_id IS NOT NULL AND status IN ('PENDING','RETRY','FAILED','SENDING');
CREATE INDEX idx_notification_outbox_retention ON notification_outbox(created_at, status);
CREATE INDEX idx_notification_events_retention ON notification_events(created_at, status);

ALTER TABLE notification_outbox
    ADD CONSTRAINT chk_notification_target_version CHECK (
        (target_id IS NULL AND target_version IS NULL)
        OR (target_id IS NOT NULL AND target_version IS NOT NULL AND target_version >= 0)
    ),
    ADD CONSTRAINT chk_notification_sending_started CHECK (
        status <> 'SENDING' OR send_started_at IS NOT NULL
    );

-- Current enum is stored as varchar; SENDING is an explicit local intent marker.
COMMENT ON COLUMN notification_outbox.status IS
    'At-least-once delivery lifecycle: PENDING/RETRY -> SENDING -> DELIVERED or RETRY/FAILED; CANCELLED is best-effort revocation.';
