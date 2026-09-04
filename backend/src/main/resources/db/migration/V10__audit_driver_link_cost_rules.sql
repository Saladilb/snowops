ALTER TABLE work_sessions
    ADD COLUMN billing_mode varchar(40) NOT NULL DEFAULT 'HOURLY',
    ADD COLUMN fixed_fee_kopecks bigint NOT NULL DEFAULT 0,
    ADD COLUMN rounding_minutes integer NOT NULL DEFAULT 0,
    ADD COLUMN driver_token_issued_at timestamptz,
    ADD COLUMN driver_token_expires_at timestamptz,
    ADD COLUMN driver_token_revoked_at timestamptz,
    ADD COLUMN driver_token_version integer NOT NULL DEFAULT 1;

UPDATE work_sessions
SET driver_token_issued_at = now(),
    driver_token_expires_at = now() + interval '7 days'
WHERE driver_token_issued_at IS NULL;

ALTER TABLE work_sessions
    ADD CONSTRAINT chk_work_sessions_fixed_fee CHECK (fixed_fee_kopecks >= 0),
    ADD CONSTRAINT chk_work_sessions_rounding_minutes CHECK (rounding_minutes >= 0),
    ADD CONSTRAINT chk_work_sessions_driver_token_version CHECK (driver_token_version > 0);

ALTER TABLE cost_calculations
    ADD COLUMN billing_mode varchar(40) NOT NULL DEFAULT 'HOURLY',
    ADD COLUMN fixed_fee_kopecks bigint NOT NULL DEFAULT 0,
    ADD COLUMN rounding_minutes integer NOT NULL DEFAULT 0;

ALTER TABLE cost_calculations
    ADD CONSTRAINT chk_cost_calculations_fixed_fee CHECK (fixed_fee_kopecks >= 0),
    ADD CONSTRAINT chk_cost_calculations_rounding_minutes CHECK (rounding_minutes >= 0);

CREATE TABLE audit_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    work_session_id uuid REFERENCES work_sessions(id) ON DELETE CASCADE,
    settlement_id uuid REFERENCES settlements(id) ON DELETE CASCADE,
    event_type varchar(40) NOT NULL,
    actor varchar(255) NOT NULL,
    actor_role varchar(40) NOT NULL,
    details varchar(4000),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_audit_events_work_session_created ON audit_events(work_session_id, created_at DESC);
CREATE INDEX idx_audit_events_settlement_created ON audit_events(settlement_id, created_at DESC);
