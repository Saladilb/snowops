-- SnowOps v33: mandatory season binding, immutable close snapshots,
-- notification fan-out isolation and streamed recovery storage.

CREATE EXTENSION IF NOT EXISTS btree_gist;

-- ---------------------------------------------------------------------------
-- Season integrity and immutable close snapshot
-- ---------------------------------------------------------------------------
DROP TRIGGER IF EXISTS trg_season_budget_lifecycle ON season_budgets;

ALTER TABLE season_budgets
    ADD COLUMN close_snapshot_at timestamptz,
    ADD COLUMN close_snapshot_source varchar(40),
    ADD COLUMN close_published_sessions integer,
    ADD COLUMN close_completed_operations integer,
    ADD COLUMN close_total_billable_minutes bigint,
    ADD COLUMN close_total_calculated_amount_kopecks bigint,
    ADD COLUMN close_total_approved_amount_kopecks bigint,
    ADD COLUMN close_total_material_amount_kopecks bigint,
    ADD COLUMN close_total_operation_spend_kopecks bigint,
    ADD COLUMN close_priority_coverage_percent double precision,
    ADD COLUMN close_residential_coverage_percent double precision,
    ADD COLUMN close_incident_count integer,
    ADD COLUMN close_first_published_at timestamptz,
    ADD COLUMN close_last_published_at timestamptz;

-- Stop before guessing if old configured seasons already overlap.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM season_budgets left_budget
        JOIN season_budgets right_budget
          ON right_budget.settlement_id = left_budget.settlement_id
         AND right_budget.id > left_budget.id
         AND daterange(right_budget.season_start, right_budget.season_end, '[]')
             && daterange(left_budget.season_start, left_budget.season_end, '[]')
    ) THEN
        RAISE EXCEPTION 'V46 cannot continue: configured seasons overlap';
    END IF;
END $$;

-- Reject an ambiguous operation mapping before assigning nullable legacy rows.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM work_operations operation
        JOIN season_budgets budget
          ON budget.settlement_id = operation.settlement_id
         AND COALESCE(operation.started_at, operation.created_at)::date
             BETWEEN budget.season_start AND budget.season_end
        WHERE operation.season_budget_id IS NULL
        GROUP BY operation.id
        HAVING count(*) > 1
    ) THEN
        RAISE EXCEPTION 'V46 cannot map legacy operations: multiple seasons contain the same operation date';
    END IF;
END $$;

UPDATE work_operations operation
SET season_budget_id = (
    SELECT budget.id
    FROM season_budgets budget
    WHERE budget.settlement_id = operation.settlement_id
      AND COALESCE(operation.started_at, operation.created_at)::date
          BETWEEN budget.season_start AND budget.season_end
    ORDER BY budget.season_start DESC
    LIMIT 1
)
WHERE operation.season_budget_id IS NULL
  AND EXISTS (
      SELECT 1
      FROM season_budgets budget
      WHERE budget.settlement_id = operation.settlement_id
        AND COALESCE(operation.started_at, operation.created_at)::date
            BETWEEN budget.season_start AND budget.season_end
  );

-- Create deterministic closed legacy periods only where no configured period overlaps.
WITH remaining AS (
    SELECT operation.settlement_id,
           CASE
               WHEN EXTRACT(MONTH FROM COALESCE(operation.started_at, operation.created_at)) >= 7
                   THEN EXTRACT(YEAR FROM COALESCE(operation.started_at, operation.created_at))::integer
               ELSE EXTRACT(YEAR FROM COALESCE(operation.started_at, operation.created_at))::integer - 1
           END AS start_year
    FROM work_operations operation
    WHERE operation.season_budget_id IS NULL
    GROUP BY operation.settlement_id,
             CASE
                 WHEN EXTRACT(MONTH FROM COALESCE(operation.started_at, operation.created_at)) >= 7
                     THEN EXTRACT(YEAR FROM COALESCE(operation.started_at, operation.created_at))::integer
                 ELSE EXTRACT(YEAR FROM COALESCE(operation.started_at, operation.created_at))::integer - 1
             END
), periods AS (
    SELECT settlement_id,
           make_date(start_year, 7, 1) AS season_start,
           make_date(start_year + 1, 6, 30) AS season_end
    FROM remaining
)
INSERT INTO season_budgets(
    id, settlement_id, season_start, season_end, budget_kopecks, warning_threshold_percent,
    status, activated_at, activated_by, closed_at, closed_by, close_reason,
    close_snapshot_at, close_snapshot_source, close_published_sessions, close_completed_operations,
    close_total_billable_minutes, close_total_calculated_amount_kopecks,
    close_total_approved_amount_kopecks, close_total_material_amount_kopecks,
    close_total_operation_spend_kopecks, close_priority_coverage_percent,
    close_residential_coverage_percent, close_incident_count,
    close_first_published_at, close_last_published_at,
    version, created_at, updated_at)
SELECT gen_random_uuid(), period.settlement_id, period.season_start, period.season_end, 0, 80,
       'CLOSED', now(), 'migration-v46', now(), 'migration-v46', 'LEGACY_OPERATION_PERIOD',
       now(), 'MIGRATED_UNAVAILABLE', 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, NULL, NULL,
       0, now(), now()
FROM periods period
WHERE NOT EXISTS (
    SELECT 1
    FROM season_budgets budget
    WHERE budget.settlement_id = period.settlement_id
      AND daterange(budget.season_start, budget.season_end, '[]')
          && daterange(period.season_start, period.season_end, '[]')
);

UPDATE work_operations operation
SET season_budget_id = budget.id
FROM season_budgets budget
WHERE operation.season_budget_id IS NULL
  AND budget.settlement_id = operation.settlement_id
  AND COALESCE(operation.started_at, operation.created_at)::date
      BETWEEN budget.season_start AND budget.season_end;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM work_operations WHERE season_budget_id IS NULL) THEN
        RAISE EXCEPTION 'V46 cannot map every legacy operation to one season; resolve partial periods manually';
    END IF;
END $$;

-- Snapshot already closed v45 seasons from the matching aggregate when available.
WITH matching_aggregate AS (
    SELECT DISTINCT ON (budget.id)
           budget.id AS budget_id,
           aggregate.published_sessions, aggregate.completed_operations,
           aggregate.total_billable_minutes, aggregate.total_calculated_amount_kopecks,
           aggregate.total_approved_amount_kopecks, aggregate.total_material_amount_kopecks,
           aggregate.total_operation_spend_kopecks, aggregate.priority_coverage_percent,
           aggregate.residential_coverage_percent, aggregate.incident_count,
           aggregate.first_published_at, aggregate.last_published_at
    FROM season_budgets budget
    LEFT JOIN season_aggregates aggregate
      ON aggregate.settlement_id = budget.settlement_id
     AND aggregate.season_start = budget.season_start
     AND aggregate.season_end = budget.season_end
    WHERE budget.status = 'CLOSED' AND budget.close_snapshot_at IS NULL
    ORDER BY budget.id, aggregate.last_recalculated_at DESC NULLS LAST
)
UPDATE season_budgets budget
SET close_snapshot_at = COALESCE(budget.closed_at, budget.updated_at, now()),
    close_snapshot_source = CASE WHEN aggregate.budget_id IS NULL OR aggregate.published_sessions IS NULL
                                 THEN 'MIGRATED_UNAVAILABLE' ELSE 'MIGRATED_AGGREGATE' END,
    close_published_sessions = COALESCE(aggregate.published_sessions, 0),
    close_completed_operations = COALESCE(aggregate.completed_operations, 0),
    close_total_billable_minutes = COALESCE(aggregate.total_billable_minutes, 0),
    close_total_calculated_amount_kopecks = COALESCE(aggregate.total_calculated_amount_kopecks, 0),
    close_total_approved_amount_kopecks = COALESCE(aggregate.total_approved_amount_kopecks, 0),
    close_total_material_amount_kopecks = COALESCE(aggregate.total_material_amount_kopecks, 0),
    close_total_operation_spend_kopecks = COALESCE(aggregate.total_operation_spend_kopecks, 0),
    close_priority_coverage_percent = COALESCE(aggregate.priority_coverage_percent, 0),
    close_residential_coverage_percent = COALESCE(aggregate.residential_coverage_percent, 0),
    close_incident_count = COALESCE(aggregate.incident_count, 0),
    close_first_published_at = aggregate.first_published_at,
    close_last_published_at = aggregate.last_published_at
FROM matching_aggregate aggregate
WHERE aggregate.budget_id = budget.id;

-- Closed seasons without an aggregate still receive an explicit, visibly weak legacy snapshot.
UPDATE season_budgets
SET close_snapshot_at = COALESCE(closed_at, updated_at, now()),
    close_snapshot_source = 'MIGRATED_UNAVAILABLE',
    close_published_sessions = 0,
    close_completed_operations = 0,
    close_total_billable_minutes = 0,
    close_total_calculated_amount_kopecks = 0,
    close_total_approved_amount_kopecks = 0,
    close_total_material_amount_kopecks = 0,
    close_total_operation_spend_kopecks = 0,
    close_priority_coverage_percent = 0,
    close_residential_coverage_percent = 0,
    close_incident_count = 0
WHERE status = 'CLOSED' AND close_snapshot_at IS NULL;

ALTER TABLE work_operations ALTER COLUMN season_budget_id SET NOT NULL;

ALTER TABLE season_budgets
    ADD CONSTRAINT ex_season_budget_no_overlap
    EXCLUDE USING gist (
        settlement_id WITH =,
        daterange(season_start, season_end, '[]') WITH &&
    );

ALTER TABLE season_budgets
    ADD CONSTRAINT chk_closed_season_snapshot CHECK (
        (status <> 'CLOSED' AND close_snapshot_at IS NULL AND close_snapshot_source IS NULL)
        OR (
            status = 'CLOSED'
            AND close_snapshot_at IS NOT NULL
            AND close_snapshot_source IN ('LIVE_CAPTURED','MIGRATED_AGGREGATE','MIGRATED_UNAVAILABLE')
            AND close_published_sessions IS NOT NULL
            AND close_completed_operations IS NOT NULL
            AND close_total_billable_minutes IS NOT NULL
            AND close_total_calculated_amount_kopecks IS NOT NULL
            AND close_total_approved_amount_kopecks IS NOT NULL
            AND close_total_material_amount_kopecks IS NOT NULL
            AND close_total_operation_spend_kopecks IS NOT NULL
            AND close_priority_coverage_percent IS NOT NULL
            AND close_residential_coverage_percent IS NOT NULL
            AND close_incident_count IS NOT NULL
        )
    );

CREATE TRIGGER trg_season_budget_lifecycle
BEFORE UPDATE ON season_budgets FOR EACH ROW EXECUTE FUNCTION snowops_guard_closed_season();

CREATE OR REPLACE FUNCTION snowops_guard_operation_season()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    season_settlement uuid;
    season_status varchar(40);
BEGIN
    IF NEW.season_budget_id IS NULL THEN
        RAISE EXCEPTION 'Every work operation must belong to a season';
    END IF;

    SELECT settlement_id, status
    INTO season_settlement, season_status
    FROM season_budgets
    WHERE id = NEW.season_budget_id
    FOR KEY SHARE;

    IF season_settlement IS NULL OR season_settlement <> NEW.settlement_id THEN
        RAISE EXCEPTION 'Operation season belongs to another settlement';
    END IF;
    IF TG_OP = 'INSERT' AND season_status <> 'ACTIVE' THEN
        RAISE EXCEPTION 'New operation requires an active season';
    END IF;
    IF TG_OP = 'UPDATE' AND NEW.season_budget_id IS DISTINCT FROM OLD.season_budget_id THEN
        RAISE EXCEPTION 'Operation season is immutable';
    END IF;
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_work_operation_season ON work_operations;
CREATE TRIGGER trg_work_operation_season
BEFORE INSERT OR UPDATE ON work_operations
FOR EACH ROW EXECUTE FUNCTION snowops_guard_operation_season();

-- ---------------------------------------------------------------------------
-- Notification intent queue. Main business transactions persist only an event;
-- target decryption, DNS validation and delivery fan-out happen afterwards.
-- ---------------------------------------------------------------------------
CREATE TABLE notification_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_id uuid REFERENCES settlements(id) ON DELETE RESTRICT,
    work_session_id uuid REFERENCES work_sessions(id) ON DELETE RESTRICT,
    operation_id uuid REFERENCES work_operations(id) ON DELETE RESTRICT,
    event_type varchar(120) NOT NULL,
    event_category varchar(40) NOT NULL,
    payload_json text NOT NULL,
    status varchar(40) NOT NULL DEFAULT 'PENDING',
    attempts integer NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    expanded_at timestamptz,
    last_error varchar(2000),
    claimed_by varchar(255),
    claimed_until timestamptz,
    idempotency_key varchar(255) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT chk_notification_event_status CHECK (status IN ('PENDING','RETRY','EXPANDED','FAILED')),
    CONSTRAINT chk_notification_event_attempts CHECK (attempts >= 0),
    CONSTRAINT uk_notification_event_idempotency UNIQUE(idempotency_key)
);
CREATE INDEX idx_notification_events_claimable
    ON notification_events(status, next_attempt_at, claimed_until)
    WHERE status IN ('PENDING','RETRY');

ALTER TABLE notification_outbox
    ADD COLUMN target_id uuid REFERENCES settlement_notification_targets(id) ON DELETE SET NULL,
    ADD COLUMN cancelled_at timestamptz,
    ADD COLUMN cancelled_reason varchar(1000);
CREATE INDEX idx_notification_outbox_target_pending
    ON notification_outbox(target_id, status, created_at)
    WHERE target_id IS NOT NULL AND status IN ('PENDING','RETRY','FAILED');

-- Pre-v33 deliveries are not bound to a target and therefore cannot be safely
-- revoked or rehydrated. Cancel every undelivered legacy row, then redact plaintext.
UPDATE notification_outbox
SET status = 'CANCELLED',
    cancelled_at = now(),
    cancelled_reason = 'LEGACY_TARGET_UNBOUND',
    last_error = COALESCE(last_error, 'Legacy delivery was cancelled during V46 migration'),
    destination = CASE WHEN destination_ciphertext IS NULL THEN 'legacy-redacted' ELSE destination END
WHERE target_id IS NULL AND status IN ('PENDING','RETRY','FAILED');
UPDATE notification_outbox
SET destination = 'legacy-redacted'
WHERE destination_ciphertext IS NULL;

-- ---------------------------------------------------------------------------
-- Recovery provenance, object storage, retention and full decision immutability
-- ---------------------------------------------------------------------------
ALTER TABLE work_sessions ADD COLUMN recovery_signing_secret_ciphertext text;

ALTER TABLE recovery_packages
    ALTER COLUMN payload_ciphertext DROP NOT NULL,
    ADD COLUMN storage_object_id uuid REFERENCES media_storage_objects(id) ON DELETE RESTRICT,
    ADD COLUMN storage_key varchar(1000),
    ADD COLUMN storage_backend varchar(20),
    ADD COLUMN payload_hmac_sha256 varchar(64),
    ADD COLUMN provenance varchar(40) NOT NULL DEFAULT 'UNVERIFIED_IMPORT',
    ADD COLUMN content_expires_at timestamptz,
    ADD COLUMN legal_hold boolean NOT NULL DEFAULT false,
    ADD COLUMN purged_at timestamptz,
    ADD COLUMN purged_by varchar(255),
    ADD COLUMN purge_reason varchar(1000);

UPDATE recovery_packages
SET content_expires_at = created_at + interval '90 days'
WHERE content_expires_at IS NULL;

ALTER TABLE recovery_packages
    ALTER COLUMN content_expires_at SET NOT NULL,
    ADD CONSTRAINT chk_recovery_storage_location CHECK (
        (purged_at IS NULL AND payload_ciphertext IS NOT NULL AND storage_object_id IS NULL AND storage_key IS NULL)
        OR (purged_at IS NULL AND payload_ciphertext IS NULL AND storage_object_id IS NOT NULL
            AND storage_key IS NOT NULL AND storage_backend IS NOT NULL)
        OR (purged_at IS NOT NULL AND payload_ciphertext IS NULL AND storage_object_id IS NULL
            AND storage_key IS NULL AND storage_backend IS NULL)
    ),
    ADD CONSTRAINT chk_recovery_provenance CHECK (
        provenance IN ('DRIVER_SESSION_SIGNED','UNVERIFIED_IMPORT')
    ),
    ADD CONSTRAINT chk_recovery_hmac CHECK (
        (provenance = 'DRIVER_SESSION_SIGNED' AND payload_hmac_sha256 ~ '^[0-9a-f]{64}$')
        OR (provenance = 'UNVERIFIED_IMPORT')
    ),
    ADD CONSTRAINT chk_recovery_purge CHECK (
        (purged_at IS NULL AND purged_by IS NULL AND purge_reason IS NULL)
        OR (purged_at IS NOT NULL AND purged_by IS NOT NULL AND purge_reason IS NOT NULL)
    );
CREATE INDEX idx_recovery_content_retention
    ON recovery_packages(content_expires_at, legal_hold, purged_at)
    WHERE legal_hold = false AND purged_at IS NULL;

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
    ) THEN
        RAISE EXCEPTION 'Recovery package source metadata is immutable';
    END IF;

    IF TG_OP = 'UPDATE' AND OLD.status <> 'QUARANTINED' AND (
        NEW.status IS DISTINCT FROM OLD.status OR
        NEW.corrective_session_id IS DISTINCT FROM OLD.corrective_session_id OR
        NEW.decided_by IS DISTINCT FROM OLD.decided_by OR
        NEW.decided_at IS DISTINCT FROM OLD.decided_at OR
        NEW.decision_reason IS DISTINCT FROM OLD.decision_reason
    ) THEN
        RAISE EXCEPTION 'Recovery package decision is immutable';
    END IF;

    IF TG_OP = 'UPDATE' AND OLD.purged_at IS NOT NULL AND ROW(
        NEW.purged_at, NEW.purged_by, NEW.purge_reason,
        NEW.payload_ciphertext, NEW.storage_object_id, NEW.storage_key, NEW.storage_backend
    ) IS DISTINCT FROM ROW(
        OLD.purged_at, OLD.purged_by, OLD.purge_reason,
        OLD.payload_ciphertext, OLD.storage_object_id, OLD.storage_key, OLD.storage_backend
    ) THEN
        RAISE EXCEPTION 'Purged recovery content cannot be restored in place';
    END IF;
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_recovery_package_immutable ON recovery_packages;
CREATE TRIGGER trg_recovery_package_immutable
BEFORE UPDATE ON recovery_packages
FOR EACH ROW EXECUTE FUNCTION snowops_guard_recovery_package();
