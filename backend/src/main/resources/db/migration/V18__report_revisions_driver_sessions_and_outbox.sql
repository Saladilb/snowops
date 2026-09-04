-- Shared signed snapshots, correctable published reports, one-time driver links and durable outbox.

CREATE TABLE report_snapshots (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    work_session_id uuid NOT NULL REFERENCES work_sessions(id) ON DELETE RESTRICT,
    revision integer NOT NULL,
    schema_version integer NOT NULL,
    snapshot_json text NOT NULL,
    snapshot_sha256 varchar(64) NOT NULL,
    snapshot_hmac_sha256 varchar(64) NOT NULL,
    generated_at timestamptz NOT NULL,
    published_at timestamptz NOT NULL,
    published_by varchar(255) NOT NULL,
    previous_snapshot_id uuid REFERENCES report_snapshots(id) ON DELETE RESTRICT,
    correction_reason varchar(2000),
    CONSTRAINT uk_report_snapshot_revision UNIQUE(work_session_id, revision),
    CONSTRAINT chk_report_snapshot_hashes CHECK (
        snapshot_sha256 ~ '^[0-9a-f]{64}$' AND snapshot_hmac_sha256 ~ '^[0-9a-f]{64}$'
    ),
    CONSTRAINT chk_report_snapshot_revision CHECK (revision > 0 AND schema_version > 0)
);
CREATE INDEX idx_report_snapshots_session_published ON report_snapshots(work_session_id, published_at DESC);

ALTER TABLE reports DROP CONSTRAINT IF EXISTS uk_session_report_type;
ALTER TABLE reports
    ADD COLUMN report_snapshot_id uuid REFERENCES report_snapshots(id) ON DELETE RESTRICT,
    ADD COLUMN revision integer NOT NULL DEFAULT 1,
    ADD COLUMN supersedes_report_id uuid REFERENCES reports(id) ON DELETE RESTRICT,
    ADD COLUMN replaced_by_report_id uuid REFERENCES reports(id) ON DELETE RESTRICT,
    ADD COLUMN correction_reason varchar(2000),
    ADD COLUMN revoked_at timestamptz,
    ADD COLUMN revoked_by varchar(255),
    ADD COLUMN version bigint NOT NULL DEFAULT 0;
CREATE UNIQUE INDEX uk_reports_session_type_revision ON reports(work_session_id, type, revision);
CREATE UNIQUE INDEX uk_reports_current_type ON reports(work_session_id, type)
    WHERE replaced_by_report_id IS NULL AND revoked_at IS NULL;
CREATE INDEX idx_reports_snapshot ON reports(report_snapshot_id);

-- Existing v9 report rows remain on their legacy per-row SHA-256 snapshot.
-- A migration cannot calculate a trustworthy HMAC without the deployment secret, so it must not invent one.
-- Every report published or corrected after v10 uses report_snapshots and a real HMAC.

CREATE TABLE driver_web_sessions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    work_session_id uuid NOT NULL REFERENCES work_sessions(id) ON DELETE RESTRICT,
    token_hash varchar(64) NOT NULL UNIQUE,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    last_seen_at timestamptz NOT NULL DEFAULT now(),
    revoked_at timestamptz,
    remote_addr varchar(64),
    user_agent_hash varchar(64),
    CONSTRAINT chk_driver_web_session_expiry CHECK (expires_at > created_at)
);
CREATE INDEX idx_driver_web_sessions_work_session ON driver_web_sessions(work_session_id, expires_at DESC);
CREATE INDEX idx_driver_web_sessions_active ON driver_web_sessions(expires_at) WHERE revoked_at IS NULL;

CREATE TABLE notification_outbox (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_id uuid REFERENCES settlements(id) ON DELETE RESTRICT,
    work_session_id uuid REFERENCES work_sessions(id) ON DELETE RESTRICT,
    operation_id uuid REFERENCES work_operations(id) ON DELETE RESTRICT,
    channel varchar(40) NOT NULL,
    destination varchar(1000) NOT NULL,
    event_type varchar(120) NOT NULL,
    payload_json text NOT NULL,
    status varchar(40) NOT NULL DEFAULT 'PENDING',
    attempts integer NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    delivered_at timestamptz,
    last_error varchar(2000),
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT chk_notification_attempts CHECK (attempts >= 0)
);
CREATE INDEX idx_notification_outbox_pending ON notification_outbox(status, next_attempt_at)
    WHERE status IN ('PENDING', 'RETRY');

CREATE TABLE media_storage_objects (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    storage_key varchar(1000) NOT NULL UNIQUE,
    status varchar(40) NOT NULL DEFAULT 'STAGING',
    expected_sha256 varchar(64),
    expected_size_bytes bigint,
    created_at timestamptz NOT NULL DEFAULT now(),
    finalized_at timestamptz,
    delete_requested_at timestamptz,
    deleted_at timestamptz,
    last_error varchar(2000),
    CONSTRAINT chk_media_storage_size CHECK (expected_size_bytes IS NULL OR expected_size_bytes >= 0)
);
ALTER TABLE evidence_media
    ADD COLUMN storage_object_id uuid REFERENCES media_storage_objects(id) ON DELETE RESTRICT,
    ADD COLUMN version bigint NOT NULL DEFAULT 0;
CREATE INDEX idx_evidence_storage_object ON evidence_media(storage_object_id);
