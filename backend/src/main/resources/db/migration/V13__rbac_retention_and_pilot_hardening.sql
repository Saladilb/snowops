CREATE TABLE user_accounts (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    username varchar(120) NOT NULL UNIQUE,
    password_hash varchar(255) NOT NULL,
    display_name varchar(255),
    email varchar(255),
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE user_memberships (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES user_accounts(id) ON DELETE CASCADE,
    organization_id uuid REFERENCES organizations(id) ON DELETE CASCADE,
    settlement_id uuid REFERENCES settlements(id) ON DELETE CASCADE,
    role varchar(40) NOT NULL,
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT chk_user_membership_scope CHECK (
        role = 'SYSTEM_ADMIN' OR organization_id IS NOT NULL OR settlement_id IS NOT NULL
    )
);
CREATE INDEX idx_user_memberships_user ON user_memberships(user_id, active);
CREATE INDEX idx_user_memberships_org ON user_memberships(organization_id, active);
CREATE INDEX idx_user_memberships_settlement ON user_memberships(settlement_id, active);

INSERT INTO user_accounts(username, password_hash, display_name, active)
VALUES ('admin', '{noop}snowops-demo', 'Demo administrator', true)
ON CONFLICT (username) DO NOTHING;

INSERT INTO user_memberships(user_id, role, active)
SELECT id, 'SYSTEM_ADMIN', true
FROM user_accounts
WHERE username = 'admin'
ON CONFLICT DO NOTHING;

ALTER TABLE settlements
    ADD COLUMN gps_retention_days integer NOT NULL DEFAULT 180,
    ADD COLUMN report_retention_days integer NOT NULL DEFAULT 1095,
    ADD COLUMN evidence_retention_hours integer NOT NULL DEFAULT 72;

ALTER TABLE settlements
    ADD CONSTRAINT chk_settlements_gps_retention CHECK (gps_retention_days BETWEEN 1 AND 3650),
    ADD CONSTRAINT chk_settlements_report_retention CHECK (report_retention_days BETWEEN 30 AND 3650),
    ADD CONSTRAINT chk_settlements_evidence_retention CHECK (evidence_retention_hours BETWEEN 1 AND 720);
