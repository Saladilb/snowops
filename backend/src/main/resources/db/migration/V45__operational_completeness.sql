-- SnowOps v32: recovery quarantine, tenant notification targets and explicit season lifecycle.

ALTER TABLE season_aggregates
    ADD COLUMN total_material_amount_kopecks bigint NOT NULL DEFAULT 0,
    ADD COLUMN total_operation_spend_kopecks bigint NOT NULL DEFAULT 0;

ALTER TABLE season_budgets
    ADD COLUMN status varchar(40) NOT NULL DEFAULT 'DRAFT',
    ADD COLUMN activated_at timestamptz,
    ADD COLUMN activated_by varchar(255),
    ADD COLUMN closed_at timestamptz,
    ADD COLUMN closed_by varchar(255),
    ADD COLUMN close_reason varchar(2000),
    ADD COLUMN copied_from_id uuid REFERENCES season_budgets(id) ON DELETE RESTRICT;

WITH ranked AS (
    SELECT id, row_number() OVER (PARTITION BY settlement_id ORDER BY season_start DESC, created_at DESC) AS rn
    FROM season_budgets
)
UPDATE season_budgets b
SET status = CASE WHEN ranked.rn = 1 THEN 'ACTIVE' ELSE 'CLOSED' END,
    activated_at = COALESCE(b.created_at, now()),
    activated_by = 'migration-v45',
    closed_at = CASE WHEN ranked.rn = 1 THEN NULL ELSE COALESCE(b.updated_at, now()) END,
    closed_by = CASE WHEN ranked.rn = 1 THEN NULL ELSE 'migration-v45' END,
    close_reason = CASE WHEN ranked.rn = 1 THEN NULL ELSE 'LEGACY_SEASON' END
FROM ranked WHERE ranked.id = b.id;

ALTER TABLE season_budgets
    ADD CONSTRAINT chk_season_status CHECK (status IN ('DRAFT','ACTIVE','CLOSED')),
    ADD CONSTRAINT chk_season_activation CHECK (
        (status = 'DRAFT' AND activated_at IS NULL AND activated_by IS NULL AND closed_at IS NULL AND closed_by IS NULL)
        OR (status = 'ACTIVE' AND activated_at IS NOT NULL AND activated_by IS NOT NULL AND closed_at IS NULL AND closed_by IS NULL)
        OR (status = 'CLOSED' AND activated_at IS NOT NULL AND activated_by IS NOT NULL AND closed_at IS NOT NULL AND closed_by IS NOT NULL)
    );
CREATE UNIQUE INDEX uk_season_budget_one_active
    ON season_budgets(settlement_id) WHERE status = 'ACTIVE';
CREATE INDEX idx_season_budget_status ON season_budgets(settlement_id, status, season_start DESC);

CREATE OR REPLACE FUNCTION snowops_guard_closed_season()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'CLOSED' AND ROW(NEW.*) IS DISTINCT FROM ROW(OLD.*) THEN
        RAISE EXCEPTION 'Closed season is immutable';
    END IF;
    IF OLD.status = 'ACTIVE' AND NEW.status = 'DRAFT' THEN
        RAISE EXCEPTION 'Active season cannot return to draft';
    END IF;
    IF OLD.status = 'CLOSED' AND NEW.status <> 'CLOSED' THEN
        RAISE EXCEPTION 'Closed season cannot be reopened';
    END IF;
    RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS trg_season_budget_lifecycle ON season_budgets;
CREATE TRIGGER trg_season_budget_lifecycle
BEFORE UPDATE ON season_budgets FOR EACH ROW EXECUTE FUNCTION snowops_guard_closed_season();

CREATE TABLE settlement_notification_targets (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_id uuid NOT NULL REFERENCES settlements(id) ON DELETE CASCADE,
    channel varchar(40) NOT NULL,
    name varchar(255) NOT NULL,
    destination_ciphertext text NOT NULL,
    secret_ciphertext text,
    destination_mask varchar(255) NOT NULL,
    destination_fingerprint varchar(64) NOT NULL,
    event_categories varchar(500) NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    created_by varchar(255) NOT NULL,
    updated_by varchar(255) NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT chk_notification_target_channel CHECK (channel IN ('TELEGRAM','WEBHOOK')),
    CONSTRAINT uk_notification_target_destination UNIQUE(settlement_id, channel, destination_fingerprint)
);
CREATE INDEX idx_notification_targets_enabled
    ON settlement_notification_targets(settlement_id, enabled, channel);

ALTER TABLE notification_outbox ADD COLUMN destination_ciphertext text, ADD COLUMN secret_ciphertext text;

CREATE TABLE recovery_packages (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_id uuid NOT NULL REFERENCES settlements(id) ON DELETE RESTRICT,
    work_session_id uuid NOT NULL REFERENCES work_sessions(id) ON DELETE RESTRICT,
    corrective_session_id uuid REFERENCES work_sessions(id) ON DELETE RESTRICT,
    schema_version varchar(80) NOT NULL,
    payload_sha256 varchar(64) NOT NULL,
    payload_ciphertext text NOT NULL,
    payload_size_bytes bigint NOT NULL,
    gps_points_count integer NOT NULL DEFAULT 0,
    media_items_count integer NOT NULL DEFAULT 0,
    lifecycle_command_present boolean NOT NULL DEFAULT false,
    exported_at timestamptz,
    status varchar(40) NOT NULL DEFAULT 'QUARANTINED',
    imported_by varchar(255) NOT NULL,
    decided_by varchar(255),
    decided_at timestamptz,
    decision_reason varchar(2000),
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT chk_recovery_status CHECK (status IN ('QUARANTINED','ACCEPTED','REJECTED')),
    CONSTRAINT chk_recovery_counts CHECK (gps_points_count >= 0 AND media_items_count >= 0 AND payload_size_bytes > 0),
    CONSTRAINT chk_recovery_decision CHECK (
        (status = 'QUARANTINED' AND decided_at IS NULL AND decided_by IS NULL)
        OR (status <> 'QUARANTINED' AND decided_at IS NOT NULL AND decided_by IS NOT NULL AND decision_reason IS NOT NULL)
    ),
    CONSTRAINT uk_recovery_package_payload UNIQUE(settlement_id, payload_sha256)
);
CREATE INDEX idx_recovery_packages_session ON recovery_packages(work_session_id, created_at DESC);
CREATE INDEX idx_recovery_packages_quarantine ON recovery_packages(settlement_id, status, created_at DESC);

CREATE OR REPLACE FUNCTION snowops_guard_recovery_package()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND (
        NEW.settlement_id IS DISTINCT FROM OLD.settlement_id OR
        NEW.work_session_id IS DISTINCT FROM OLD.work_session_id OR
        NEW.schema_version IS DISTINCT FROM OLD.schema_version OR
        NEW.payload_sha256 IS DISTINCT FROM OLD.payload_sha256 OR
        NEW.payload_ciphertext IS DISTINCT FROM OLD.payload_ciphertext OR
        NEW.payload_size_bytes IS DISTINCT FROM OLD.payload_size_bytes OR
        NEW.gps_points_count IS DISTINCT FROM OLD.gps_points_count OR
        NEW.media_items_count IS DISTINCT FROM OLD.media_items_count OR
        NEW.lifecycle_command_present IS DISTINCT FROM OLD.lifecycle_command_present OR
        NEW.exported_at IS DISTINCT FROM OLD.exported_at OR
        NEW.imported_by IS DISTINCT FROM OLD.imported_by
    ) THEN
        RAISE EXCEPTION 'Recovery package source data is immutable';
    END IF;
    IF TG_OP = 'UPDATE' AND OLD.status <> 'QUARANTINED' AND NEW.status IS DISTINCT FROM OLD.status THEN
        RAISE EXCEPTION 'Recovery package decision is immutable';
    END IF;
    RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS trg_recovery_package_immutable ON recovery_packages;
CREATE TRIGGER trg_recovery_package_immutable
BEFORE UPDATE ON recovery_packages FOR EACH ROW EXECUTE FUNCTION snowops_guard_recovery_package();
