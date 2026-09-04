ALTER TABLE settlements
    ADD COLUMN IF NOT EXISTS product_mode varchar(40) NOT NULL DEFAULT 'SETTLEMENT';

ALTER TABLE settlements
    ADD CONSTRAINT chk_settlements_product_mode
    CHECK (product_mode IN ('FIRST_SNOWFALL','SETTLEMENT','MULTI_SITE','MUNICIPAL','ADVANCED'));

CREATE TABLE activation_campaigns (
    id uuid PRIMARY KEY,
    settlement_id uuid NOT NULL REFERENCES settlements(id),
    status varchar(40) NOT NULL,
    first_session_id uuid NULL REFERENCES work_sessions(id),
    source varchar(80) NOT NULL DEFAULT 'DIRECT',
    created_by varchar(255) NOT NULL,
    expires_at timestamptz NOT NULL,
    completed_at timestamptz NULL,
    converted_at timestamptz NULL,
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ux_activation_campaign_first_session UNIQUE (first_session_id),
    CONSTRAINT chk_activation_campaign_status CHECK (
        status IN ('SETUP','READY','FIRST_RUN_ACTIVE','RESULT_READY','COMPLETED','CONVERTED','EXPIRED')
    ),
    CONSTRAINT chk_activation_campaign_session_state CHECK (
        status IN ('SETUP','READY','EXPIRED') OR first_session_id IS NOT NULL
    ),
    CONSTRAINT chk_activation_campaign_completion_state CHECK (
        (status IN ('COMPLETED','CONVERTED') AND completed_at IS NOT NULL)
        OR (status NOT IN ('COMPLETED','CONVERTED') AND completed_at IS NULL)
    ),
    CONSTRAINT chk_activation_campaign_conversion_state CHECK (
        (status = 'CONVERTED' AND converted_at IS NOT NULL)
        OR (status <> 'CONVERTED' AND converted_at IS NULL)
    )
);

CREATE UNIQUE INDEX ux_activation_campaign_open_per_settlement
    ON activation_campaigns(settlement_id)
    WHERE status IN ('SETUP','READY','FIRST_RUN_ACTIVE','RESULT_READY','COMPLETED');

CREATE INDEX ix_activation_campaign_settlement_created
    ON activation_campaigns(settlement_id, created_at DESC);

CREATE TABLE telegram_pairing_tokens (
    id uuid PRIMARY KEY,
    settlement_id uuid NOT NULL REFERENCES settlements(id),
    token_hash varchar(64) NOT NULL UNIQUE,
    created_by varchar(255) NOT NULL,
    expires_at timestamptz NOT NULL,
    used_at timestamptz NULL,
    telegram_username varchar(255) NULL,
    notification_target_id uuid NULL REFERENCES settlement_notification_targets(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT chk_telegram_pairing_token_hash CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_telegram_pairing_usage CHECK (
        notification_target_id IS NULL OR used_at IS NOT NULL
    )
);

CREATE INDEX ix_telegram_pairing_tokens_settlement
    ON telegram_pairing_tokens(settlement_id, created_at DESC);
CREATE INDEX ix_telegram_pairing_tokens_expiry
    ON telegram_pairing_tokens(expires_at)
    WHERE used_at IS NULL;
