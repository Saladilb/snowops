-- SnowOps v36: two-phase recovery promotion, atomic notification snapshots,
-- immutable DLQ replay and aggregate anti-splitting financial governance.

-- ---------------------------------------------------------------------------
-- Recovery content replacement remains invisible until the staged object is READY.
-- ---------------------------------------------------------------------------
CREATE TABLE recovery_storage_replacements (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    recovery_package_id uuid NOT NULL REFERENCES recovery_packages(id) ON DELETE RESTRICT,
    replacement_storage_object_id uuid NOT NULL REFERENCES media_storage_objects(id) ON DELETE RESTRICT,
    previous_storage_object_id uuid REFERENCES media_storage_objects(id) ON DELETE RESTRICT,
    replacement_kind varchar(20) NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'PENDING',
    base_content_revision integer NOT NULL,
    initiated_by varchar(255) NOT NULL,
    initiated_at timestamptz NOT NULL,
    promoted_at timestamptz,
    superseded_at timestamptz,
    superseded_by varchar(255),
    supersede_reason varchar(1000),
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT uk_recovery_replacement_object UNIQUE(replacement_storage_object_id),
    CONSTRAINT chk_recovery_replacement_kind CHECK (replacement_kind IN ('REPAIR','RESTORE')),
    CONSTRAINT chk_recovery_replacement_status CHECK (status IN ('PENDING','PROMOTED','SUPERSEDED')),
    CONSTRAINT chk_recovery_replacement_revision CHECK (base_content_revision >= 0),
    CONSTRAINT chk_recovery_replacement_objects CHECK (
        replacement_storage_object_id <> previous_storage_object_id
        AND ((replacement_kind = 'REPAIR' AND previous_storage_object_id IS NOT NULL)
          OR (replacement_kind = 'RESTORE' AND previous_storage_object_id IS NULL))
    ),
    CONSTRAINT chk_recovery_replacement_state CHECK (
        (status = 'PENDING' AND promoted_at IS NULL AND superseded_at IS NULL
            AND superseded_by IS NULL AND supersede_reason IS NULL)
        OR (status = 'PROMOTED' AND promoted_at IS NOT NULL AND superseded_at IS NULL
            AND superseded_by IS NULL AND supersede_reason IS NULL)
        OR (status = 'SUPERSEDED' AND promoted_at IS NULL AND superseded_at IS NOT NULL
            AND superseded_by IS NOT NULL AND supersede_reason IS NOT NULL)
    )
);
CREATE UNIQUE INDEX uk_recovery_replacement_pending
    ON recovery_storage_replacements(recovery_package_id) WHERE status = 'PENDING';
CREATE INDEX idx_recovery_replacement_promotable
    ON recovery_storage_replacements(status, initiated_at, id) WHERE status = 'PENDING';

CREATE OR REPLACE FUNCTION snowops_guard_recovery_package()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE replacement_valid boolean;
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
        SELECT EXISTS (
            SELECT 1 FROM recovery_storage_replacements replacement
            JOIN media_storage_objects object ON object.id = replacement.replacement_storage_object_id
            WHERE replacement.recovery_package_id = OLD.id
              AND replacement.status = 'PENDING' AND replacement.replacement_kind = 'RESTORE'
              AND replacement.base_content_revision = OLD.content_revision
              AND replacement.replacement_storage_object_id = NEW.storage_object_id
              AND object.status = 'READY'
              AND object.storage_key = NEW.storage_key
              AND object.storage_backend = NEW.storage_backend
        ) INTO replacement_valid;
        IF NOT replacement_valid OR NEW.content_revision <> OLD.content_revision + 1
           OR NEW.restored_at IS NULL OR NEW.restored_by IS NULL
           OR NEW.purged_by IS NOT NULL OR NEW.purge_reason IS NOT NULL
           OR NEW.storage_repair_count IS DISTINCT FROM OLD.storage_repair_count
           OR NEW.last_storage_repair_at IS DISTINCT FROM OLD.last_storage_repair_at
           OR NEW.last_storage_repair_by IS DISTINCT FROM OLD.last_storage_repair_by
           OR NEW.storage_object_id IS NULL OR NEW.storage_key IS NULL OR NEW.storage_backend IS NULL
           OR NEW.payload_ciphertext IS NOT NULL THEN
            RAISE EXCEPTION 'Invalid two-phase recovery content restoration';
        END IF;
        RETURN NEW;
    END IF;

    IF TG_OP = 'UPDATE' AND OLD.purged_at IS NULL AND NEW.purged_at IS NULL AND
       ROW(NEW.storage_object_id, NEW.storage_key, NEW.storage_backend)
       IS DISTINCT FROM ROW(OLD.storage_object_id, OLD.storage_key, OLD.storage_backend) THEN
        SELECT EXISTS (
            SELECT 1 FROM recovery_storage_replacements replacement
            JOIN media_storage_objects object ON object.id = replacement.replacement_storage_object_id
            WHERE replacement.recovery_package_id = OLD.id
              AND replacement.status = 'PENDING' AND replacement.replacement_kind = 'REPAIR'
              AND replacement.base_content_revision = OLD.content_revision
              AND replacement.replacement_storage_object_id = NEW.storage_object_id
              AND object.status = 'READY'
              AND object.storage_key = NEW.storage_key
              AND object.storage_backend = NEW.storage_backend
        ) INTO replacement_valid;
        IF NOT replacement_valid OR NEW.content_revision <> OLD.content_revision + 1
           OR NEW.storage_repair_count <> OLD.storage_repair_count + 1
           OR NEW.last_storage_repair_at IS NULL OR NEW.last_storage_repair_by IS NULL
           OR NEW.restored_at IS DISTINCT FROM OLD.restored_at
           OR NEW.restored_by IS DISTINCT FROM OLD.restored_by
           OR NEW.storage_object_id IS NULL OR NEW.storage_key IS NULL OR NEW.storage_backend IS NULL
           OR NEW.payload_ciphertext IS NOT NULL THEN
            RAISE EXCEPTION 'Invalid two-phase recovery storage repair';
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
    ) THEN RAISE EXCEPTION 'Purged recovery content cannot be changed except by promoted re-import'; END IF;

    IF TG_OP = 'UPDATE' AND NEW.content_revision IS DISTINCT FROM OLD.content_revision THEN
        RAISE EXCEPTION 'Recovery content revision can change only with a promoted storage replacement';
    END IF;
    RETURN NEW;
END $$;

-- ---------------------------------------------------------------------------
-- Notification failures become explicit DLQ records. Replay creates a child row.
-- ---------------------------------------------------------------------------
ALTER TABLE notification_outbox
    ADD COLUMN dead_lettered_at timestamptz,
    ADD COLUMN dead_letter_reason varchar(2000),
    ADD COLUMN replayed_from_id uuid REFERENCES notification_outbox(id) ON DELETE SET NULL,
    ADD COLUMN replay_sequence integer NOT NULL DEFAULT 0,
    ADD COLUMN replay_count integer NOT NULL DEFAULT 0,
    ADD COLUMN last_replayed_at timestamptz,
    ADD COLUMN last_replayed_by varchar(255);
UPDATE notification_outbox
SET dead_lettered_at = COALESCE(dead_lettered_at, created_at),
    dead_letter_reason = COALESCE(dead_letter_reason, last_error, 'Legacy failed delivery')
WHERE status = 'FAILED';
ALTER TABLE notification_outbox
    ADD CONSTRAINT chk_notification_dlq_state CHECK (
        status <> 'FAILED' OR (dead_lettered_at IS NOT NULL AND dead_letter_reason IS NOT NULL)
    ),
    ADD CONSTRAINT chk_notification_replay_values CHECK (
        replay_sequence >= 0 AND replay_count >= 0 AND (replayed_from_id IS NULL OR replayed_from_id <> id)
    ),
    ADD CONSTRAINT chk_notification_replay_origin CHECK (
        replayed_from_id IS NULL OR replay_sequence > 0
    );
CREATE INDEX idx_notification_outbox_replay_origin ON notification_outbox(replayed_from_id, replay_sequence)
    WHERE replayed_from_id IS NOT NULL;
CREATE UNIQUE INDEX uk_notification_outbox_active_replay ON notification_outbox(replayed_from_id)
    WHERE replayed_from_id IS NOT NULL AND status IN ('PENDING','RETRY','SENDING');
CREATE INDEX idx_notification_outbox_dlq ON notification_outbox(settlement_id, dead_lettered_at DESC, id)
    WHERE status = 'FAILED';

ALTER TABLE notification_events
    ADD COLUMN dead_lettered_at timestamptz,
    ADD COLUMN dead_letter_reason varchar(2000);
UPDATE notification_events
SET dead_lettered_at = COALESCE(dead_lettered_at, created_at),
    dead_letter_reason = COALESCE(dead_letter_reason, last_error, 'Legacy failed notification event')
WHERE status = 'FAILED';
ALTER TABLE notification_events
    ADD CONSTRAINT chk_notification_event_dlq_state CHECK (
        status <> 'FAILED' OR (dead_lettered_at IS NOT NULL AND dead_letter_reason IS NOT NULL)
    );
CREATE INDEX idx_notification_events_dlq ON notification_events(dead_lettered_at DESC, id)
    WHERE status = 'FAILED';

-- ---------------------------------------------------------------------------
-- Stable actor IDs and aggregate exposure prevent split financial approvals.
-- ---------------------------------------------------------------------------
ALTER TABLE cost_calculations
    ADD COLUMN first_approved_by_user_id uuid REFERENCES user_accounts(id) ON DELETE RESTRICT,
    ADD COLUMN second_approved_by_user_id uuid REFERENCES user_accounts(id) ON DELETE RESTRICT,
    ADD COLUMN approval_scope_exposure_kopecks bigint NOT NULL DEFAULT 0,
    ADD COLUMN approval_threshold_kopecks bigint,
    ADD COLUMN split_guard_triggered boolean NOT NULL DEFAULT false;
UPDATE cost_calculations calculation
SET first_approved_by_user_id = account.id
FROM user_accounts account
WHERE calculation.first_approved_by IS NOT NULL
  AND lower(account.username) = lower(calculation.first_approved_by);
UPDATE cost_calculations calculation
SET second_approved_by_user_id = account.id
FROM user_accounts account
WHERE calculation.second_approved_by IS NOT NULL
  AND lower(account.username) = lower(calculation.second_approved_by);
ALTER TABLE cost_calculations
    ADD CONSTRAINT chk_cost_approval_exposure CHECK (
        approval_scope_exposure_kopecks >= 0
        AND (approval_threshold_kopecks IS NULL OR approval_threshold_kopecks >= 0)
    ),
    ADD CONSTRAINT chk_cost_stable_approvers_differ CHECK (
        first_approved_by_user_id IS NULL OR second_approved_by_user_id IS NULL
        OR first_approved_by_user_id <> second_approved_by_user_id
    );
CREATE INDEX idx_cost_operation_adjustment_exposure
    ON cost_calculations(approval_status, approval_delta_kopecks)
    WHERE approval_delta_kopecks IS NOT NULL
      AND (approval_status = 'ADJUSTED' OR approval_status = 'PENDING_REVIEW');

ALTER TABLE season_adjustments
    ADD COLUMN created_by_user_id uuid REFERENCES user_accounts(id) ON DELETE RESTRICT,
    ADD COLUMN reviewed_by_user_id uuid REFERENCES user_accounts(id) ON DELETE RESTRICT,
    ADD COLUMN approval_scope_exposure_kopecks bigint NOT NULL DEFAULT 0,
    ADD COLUMN approval_threshold_kopecks bigint,
    ADD COLUMN split_guard_triggered boolean NOT NULL DEFAULT false;
UPDATE season_adjustments adjustment
SET created_by_user_id = account.id
FROM user_accounts account
WHERE lower(account.username) = lower(adjustment.created_by);
UPDATE season_adjustments adjustment
SET reviewed_by_user_id = account.id
FROM user_accounts account
WHERE adjustment.reviewed_by IS NOT NULL
  AND lower(account.username) = lower(adjustment.reviewed_by);
ALTER TABLE season_adjustments
    ADD CONSTRAINT chk_season_adjustment_exposure CHECK (
        approval_scope_exposure_kopecks >= 0
        AND (approval_threshold_kopecks IS NULL OR approval_threshold_kopecks >= 0)
    ),
    ADD CONSTRAINT chk_season_adjustment_stable_review CHECK (
        created_by_user_id IS NULL OR reviewed_by_user_id IS NULL
        OR created_by_user_id <> reviewed_by_user_id
    );
CREATE INDEX idx_season_adjustment_governed_exposure
    ON season_adjustments(season_budget_id, status, amount_kopecks)
    WHERE status <> 'REJECTED';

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
                  NEW.reference_text, NEW.reverses_adjustment_id, NEW.created_by, NEW.created_by_user_id, NEW.created_at,
                  NEW.approval_scope_exposure_kopecks, NEW.approval_threshold_kopecks, NEW.split_guard_triggered)
              IS DISTINCT FROM
              ROW(OLD.season_budget_id, OLD.category, OLD.amount_kopecks, OLD.reason, OLD.public_explanation,
                  OLD.reference_text, OLD.reverses_adjustment_id, OLD.created_by, OLD.created_by_user_id, OLD.created_at,
                  OLD.approval_scope_exposure_kopecks, OLD.approval_threshold_kopecks, OLD.split_guard_triggered)
           OR NEW.reviewed_by IS NULL OR NEW.reviewed_at IS NULL OR NEW.review_reason IS NULL
           OR (OLD.created_by_user_id IS NOT NULL AND NEW.reviewed_by_user_id = OLD.created_by_user_id)
           OR (OLD.created_by_user_id IS NULL AND lower(NEW.reviewed_by) = lower(OLD.created_by)) THEN
            RAISE EXCEPTION 'Invalid season adjustment review transition';
        END IF;
        RETURN NEW;
    END IF;

    SELECT status INTO season_status FROM season_budgets
    WHERE id = NEW.season_budget_id FOR SHARE;
    IF season_status IS NULL THEN RAISE EXCEPTION 'Season not found'; END IF;
    IF season_status <> 'CLOSED' THEN RAISE EXCEPTION 'Season adjustments require a closed season'; END IF;
    IF NEW.status = 'PENDING_APPROVAL' AND
       (NEW.reviewed_by IS NOT NULL OR NEW.reviewed_at IS NOT NULL OR NEW.review_reason IS NOT NULL
        OR NEW.reviewed_by_user_id IS NOT NULL) THEN
        RAISE EXCEPTION 'Pending adjustment cannot contain review metadata';
    END IF;
    IF NEW.status IN ('APPROVED','REJECTED') AND
       (NEW.reviewed_by IS NULL OR NEW.reviewed_at IS NULL OR NEW.review_reason IS NULL) THEN
        RAISE EXCEPTION 'Reviewed adjustment requires review metadata';
    END IF;
    IF NEW.reviewed_by IS NOT NULL AND NEW.reviewed_by NOT IN ('AUTO_POLICY','MIGRATED') AND
       ((NEW.created_by_user_id IS NOT NULL AND NEW.reviewed_by_user_id = NEW.created_by_user_id)
        OR (NEW.created_by_user_id IS NULL AND lower(NEW.reviewed_by) = lower(NEW.created_by))) THEN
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

COMMENT ON TABLE recovery_storage_replacements IS 'Two-phase recovery content replacement; package pointer changes only after READY promotion.';
COMMENT ON COLUMN notification_outbox.replayed_from_id IS 'Immutable DLQ lineage: a manual replay creates a new row instead of mutating FAILED evidence.';
COMMENT ON COLUMN cost_calculations.approval_scope_exposure_kopecks IS 'Absolute prior governed adjustment exposure in the operation at decision time.';
COMMENT ON COLUMN season_adjustments.approval_scope_exposure_kopecks IS 'Absolute prior governed adjustment exposure in the closed season at creation time.';
