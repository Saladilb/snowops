-- SnowOps v35: UX safety, financial governance and bounded operational retention.

-- ---------------------------------------------------------------------------
-- Closed-season historical denominator and two-person adjustment governance.
-- ---------------------------------------------------------------------------
ALTER TABLE season_budgets ADD COLUMN close_homes_count integer;
-- Existing closed seasons predate the denominator snapshot. Keep it NULL rather than inventing a historical value.
ALTER TABLE season_budgets
    ADD CONSTRAINT chk_season_close_homes_count CHECK (
        (status = 'CLOSED' AND (close_homes_count IS NULL OR close_homes_count > 0))
        OR (status <> 'CLOSED' AND close_homes_count IS NULL)
    );

ALTER TABLE season_adjustments
    ADD COLUMN public_explanation varchar(1000),
    ADD COLUMN status varchar(40) NOT NULL DEFAULT 'APPROVED',
    ADD COLUMN reviewed_by varchar(255),
    ADD COLUMN reviewed_at timestamptz,
    ADD COLUMN review_reason varchar(2000);
UPDATE season_adjustments
SET public_explanation = 'Историческая финансовая корректировка.',
    status = 'APPROVED', reviewed_by = 'MIGRATED', reviewed_at = created_at,
    review_reason = 'Существующая корректировка перенесена как согласованная.'
WHERE reviewed_at IS NULL;
ALTER TABLE season_adjustments ALTER COLUMN public_explanation SET NOT NULL;
ALTER TABLE season_adjustments
    ADD CONSTRAINT chk_season_adjustment_public_explanation CHECK (length(btrim(public_explanation)) > 0),
    ADD CONSTRAINT chk_season_adjustment_status CHECK (status IN ('PENDING_APPROVAL','APPROVED','REJECTED')),
    ADD CONSTRAINT chk_season_adjustment_review_state CHECK (
        (status = 'PENDING_APPROVAL' AND reviewed_by IS NULL AND reviewed_at IS NULL AND review_reason IS NULL)
        OR (status IN ('APPROVED','REJECTED') AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL AND review_reason IS NOT NULL)
    ),
    ADD CONSTRAINT chk_season_adjustment_no_self_review CHECK (
        reviewed_by IS NULL OR reviewed_by = 'AUTO_POLICY' OR reviewed_by = 'MIGRATED' OR lower(reviewed_by) <> lower(created_by)
    );
ALTER TABLE season_adjustments DROP CONSTRAINT IF EXISTS uk_season_adjustment_reversal;
CREATE UNIQUE INDEX uk_season_adjustment_active_reversal
    ON season_adjustments(reverses_adjustment_id)
    WHERE reverses_adjustment_id IS NOT NULL AND status IN ('PENDING_APPROVAL','APPROVED');
CREATE INDEX idx_season_adjustments_pending
    ON season_adjustments(season_budget_id, created_at, id)
    WHERE status = 'PENDING_APPROVAL';

CREATE OR REPLACE FUNCTION snowops_guard_season_adjustment()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE season_status varchar(40);
DECLARE original_amount bigint;
DECLARE original_season uuid;
DECLARE original_category varchar(40);
DECLARE original_status varchar(40);
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Season adjustments are immutable; add a compensating entry instead';
    END IF;
    IF TG_OP = 'UPDATE' THEN
        IF OLD.status <> 'PENDING_APPROVAL' OR NEW.status NOT IN ('APPROVED','REJECTED')
           OR ROW(NEW.season_budget_id, NEW.category, NEW.amount_kopecks, NEW.reason, NEW.public_explanation,
                  NEW.reference_text, NEW.reverses_adjustment_id, NEW.created_by, NEW.created_at)
              IS DISTINCT FROM
              ROW(OLD.season_budget_id, OLD.category, OLD.amount_kopecks, OLD.reason, OLD.public_explanation,
                  OLD.reference_text, OLD.reverses_adjustment_id, OLD.created_by, OLD.created_at)
           OR NEW.reviewed_by IS NULL OR NEW.reviewed_at IS NULL OR NEW.review_reason IS NULL
           OR lower(NEW.reviewed_by) = lower(OLD.created_by) THEN
            RAISE EXCEPTION 'Invalid season adjustment review transition';
        END IF;
        RETURN NEW;
    END IF;

    SELECT status INTO season_status FROM season_budgets
    WHERE id = NEW.season_budget_id FOR SHARE;
    IF season_status IS NULL THEN RAISE EXCEPTION 'Season not found'; END IF;
    IF season_status <> 'CLOSED' THEN RAISE EXCEPTION 'Season adjustments require a closed season'; END IF;
    IF NEW.status = 'PENDING_APPROVAL' AND
       (NEW.reviewed_by IS NOT NULL OR NEW.reviewed_at IS NOT NULL OR NEW.review_reason IS NOT NULL) THEN
        RAISE EXCEPTION 'Pending adjustment cannot contain review metadata';
    END IF;
    IF NEW.status IN ('APPROVED','REJECTED') AND
       (NEW.reviewed_by IS NULL OR NEW.reviewed_at IS NULL OR NEW.review_reason IS NULL) THEN
        RAISE EXCEPTION 'Reviewed adjustment requires review metadata';
    END IF;
    IF NEW.reviewed_by IS NOT NULL AND NEW.reviewed_by NOT IN ('AUTO_POLICY','MIGRATED')
       AND lower(NEW.reviewed_by) = lower(NEW.created_by) THEN
        RAISE EXCEPTION 'Adjustment creator cannot self-approve';
    END IF;
    IF NEW.reverses_adjustment_id IS NOT NULL THEN
        SELECT amount_kopecks, season_budget_id, category, status
        INTO original_amount, original_season, original_category, original_status
        FROM season_adjustments WHERE id = NEW.reverses_adjustment_id FOR SHARE;
        IF original_amount IS NULL OR original_status <> 'APPROVED' OR original_season <> NEW.season_budget_id
           OR NEW.category <> original_category OR NEW.amount_kopecks <> -original_amount THEN
            RAISE EXCEPTION 'Invalid season adjustment reversal';
        END IF;
    END IF;
    RETURN NEW;
END $$;

-- ---------------------------------------------------------------------------
-- Recovery review deadlines, hard expiry and storage repair revisions.
-- ---------------------------------------------------------------------------
ALTER TABLE recovery_packages
    ADD COLUMN review_due_at timestamptz,
    ADD COLUMN hard_expire_at timestamptz,
    ADD COLUMN storage_repair_count integer NOT NULL DEFAULT 0,
    ADD COLUMN last_storage_repair_at timestamptz,
    ADD COLUMN last_storage_repair_by varchar(255);
UPDATE recovery_packages
SET review_due_at = created_at + interval '14 days',
    hard_expire_at = created_at + interval '365 days'
WHERE review_due_at IS NULL OR hard_expire_at IS NULL;
ALTER TABLE recovery_packages
    ALTER COLUMN review_due_at SET NOT NULL,
    ALTER COLUMN hard_expire_at SET NOT NULL,
    ADD CONSTRAINT chk_recovery_deadlines CHECK (review_due_at > created_at AND hard_expire_at >= review_due_at),
    ADD CONSTRAINT chk_recovery_storage_repairs CHECK (
        storage_repair_count >= 0 AND
        ((storage_repair_count = 0 AND last_storage_repair_at IS NULL AND last_storage_repair_by IS NULL)
          OR (storage_repair_count > 0 AND last_storage_repair_at IS NOT NULL AND last_storage_repair_by IS NOT NULL))
    );
DROP INDEX IF EXISTS idx_recovery_content_retention;
CREATE INDEX idx_recovery_resolved_retention
    ON recovery_packages(content_expires_at, id)
    WHERE legal_hold = false AND purged_at IS NULL AND status <> 'QUARANTINED';
CREATE INDEX idx_recovery_quarantine_review
    ON recovery_packages(review_due_at, id)
    WHERE legal_hold = false AND purged_at IS NULL AND status = 'QUARANTINED';
CREATE INDEX idx_recovery_quarantine_hard_expiry
    ON recovery_packages(hard_expire_at, id)
    WHERE legal_hold = false AND purged_at IS NULL AND status = 'QUARANTINED';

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
        NEW.created_at IS DISTINCT FROM OLD.created_at OR
        NEW.review_due_at IS DISTINCT FROM OLD.review_due_at OR
        NEW.hard_expire_at IS DISTINCT FROM OLD.hard_expire_at
    ) THEN RAISE EXCEPTION 'Recovery package source metadata and deadlines are immutable'; END IF;

    IF TG_OP = 'UPDATE' AND OLD.status <> 'QUARANTINED' AND (
        NEW.status IS DISTINCT FROM OLD.status OR NEW.corrective_session_id IS DISTINCT FROM OLD.corrective_session_id OR
        NEW.decided_by IS DISTINCT FROM OLD.decided_by OR NEW.decided_at IS DISTINCT FROM OLD.decided_at OR
        NEW.decision_reason IS DISTINCT FROM OLD.decision_reason
    ) THEN RAISE EXCEPTION 'Recovery package decision is immutable'; END IF;

    IF TG_OP = 'UPDATE' AND OLD.purged_at IS NOT NULL AND NEW.purged_at IS NULL THEN
        IF NEW.content_revision <> OLD.content_revision + 1 OR NEW.restored_at IS NULL OR NEW.restored_by IS NULL
           OR NEW.storage_object_id IS NULL OR NEW.storage_key IS NULL OR NEW.storage_backend IS NULL
           OR NEW.payload_ciphertext IS NOT NULL THEN RAISE EXCEPTION 'Invalid recovery content restoration'; END IF;
        RETURN NEW;
    END IF;

    IF TG_OP = 'UPDATE' AND OLD.purged_at IS NULL AND NEW.purged_at IS NULL AND
       ROW(NEW.storage_object_id, NEW.storage_key, NEW.storage_backend)
       IS DISTINCT FROM ROW(OLD.storage_object_id, OLD.storage_key, OLD.storage_backend) THEN
        IF NEW.content_revision <> OLD.content_revision + 1
           OR NEW.storage_repair_count <> OLD.storage_repair_count + 1
           OR NEW.last_storage_repair_at IS NULL OR NEW.last_storage_repair_by IS NULL
           OR NEW.storage_object_id IS NULL OR NEW.storage_key IS NULL OR NEW.storage_backend IS NULL
           OR NEW.payload_ciphertext IS NOT NULL THEN
            RAISE EXCEPTION 'Invalid recovery storage repair';
        END IF;
        RETURN NEW;
    END IF;

    IF TG_OP = 'UPDATE' AND OLD.purged_at IS NOT NULL AND ROW(
        NEW.purged_at, NEW.purged_by, NEW.purge_reason, NEW.payload_ciphertext,
        NEW.storage_object_id, NEW.storage_key, NEW.storage_backend, NEW.content_revision,
        NEW.restored_at, NEW.restored_by, NEW.storage_repair_count, NEW.last_storage_repair_at, NEW.last_storage_repair_by
    ) IS DISTINCT FROM ROW(
        OLD.purged_at, OLD.purged_by, OLD.purge_reason, OLD.payload_ciphertext,
        OLD.storage_object_id, OLD.storage_key, OLD.storage_backend, OLD.content_revision,
        OLD.restored_at, OLD.restored_by, OLD.storage_repair_count, OLD.last_storage_repair_at, OLD.last_storage_repair_by
    ) THEN RAISE EXCEPTION 'Purged recovery content cannot be changed except by explicit re-import'; END IF;
    RETURN NEW;
END $$;

-- ---------------------------------------------------------------------------
-- Redacted failed notification metadata is eventually removed as well.
-- ---------------------------------------------------------------------------
CREATE INDEX idx_notification_outbox_redacted_failed
    ON notification_outbox(payload_redacted_at, id)
    WHERE status = 'FAILED' AND payload_redacted_at IS NOT NULL;
CREATE INDEX idx_notification_events_redacted_failed
    ON notification_events(payload_redacted_at, id)
    WHERE status = 'FAILED' AND payload_redacted_at IS NOT NULL;

COMMENT ON COLUMN recovery_packages.review_due_at IS 'Operational deadline for administrator review.';
COMMENT ON COLUMN recovery_packages.hard_expire_at IS 'Maximum unresolved quarantine lifetime unless legal hold is active.';
COMMENT ON COLUMN season_adjustments.status IS 'Large adjustments remain PENDING_APPROVAL and do not affect totals until another administrator approves.';
