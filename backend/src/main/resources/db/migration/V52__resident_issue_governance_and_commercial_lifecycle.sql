ALTER TABLE settlements
    ADD COLUMN IF NOT EXISTS resident_issue_intake_mode varchar(40) NOT NULL DEFAULT 'PUBLISHED_ONLY',
    ADD COLUMN IF NOT EXISTS resident_issue_photo_enabled boolean NOT NULL DEFAULT true;

ALTER TABLE settlements
    ADD CONSTRAINT chk_settlements_resident_issue_intake_mode
    CHECK (resident_issue_intake_mode IN ('DISABLED','PUBLISHED_ONLY','ALWAYS'));

ALTER TABLE resident_issues
    ADD COLUMN IF NOT EXISTS public_description varchar(1200) NULL,
    ADD COLUMN IF NOT EXISTS public_photo_visible boolean NOT NULL DEFAULT false;

UPDATE resident_issues
SET public_description = description
WHERE public_description IS NULL
  AND status IN ('CONFIRMED','PLANNED','IN_PROGRESS','RESOLVED');

UPDATE resident_issues
SET public_photo_visible = true
WHERE photo_storage_object_id IS NOT NULL
  AND status IN ('CONFIRMED','PLANNED','IN_PROGRESS','RESOLVED');

ALTER TABLE resident_issues
    ADD CONSTRAINT chk_resident_issue_public_photo
    CHECK (public_photo_visible = false OR photo_storage_object_id IS NOT NULL);

ALTER TABLE activation_campaigns
    ADD COLUMN IF NOT EXISTS interest_confirmed_at timestamptz NULL,
    ADD COLUMN IF NOT EXISTS contracted_at timestamptz NULL;

ALTER TABLE activation_campaigns
    DROP CONSTRAINT IF EXISTS activation_campaigns_status_check,
    DROP CONSTRAINT IF EXISTS chk_activation_campaign_status,
    DROP CONSTRAINT IF EXISTS chk_activation_campaign_session_state,
    DROP CONSTRAINT IF EXISTS chk_activation_campaign_completion_state,
    DROP CONSTRAINT IF EXISTS chk_activation_campaign_conversion_state,
    DROP CONSTRAINT IF EXISTS chk_activation_campaign_completed_at,
    DROP CONSTRAINT IF EXISTS chk_activation_campaign_converted_at;

UPDATE activation_campaigns
SET status = 'SEASON_ACTIVE',
    completed_at = COALESCE(completed_at, converted_at, now()),
    interest_confirmed_at = COALESCE(interest_confirmed_at, converted_at, now()),
    contracted_at = COALESCE(contracted_at, converted_at, now()),
    converted_at = COALESCE(converted_at, now())
WHERE status = 'CONVERTED';

ALTER TABLE activation_campaigns
    ADD CONSTRAINT chk_activation_campaign_status CHECK (
        status IN ('SETUP','READY','FIRST_RUN_ACTIVE','RESULT_READY','COMPLETED',
                   'OFFER_SHOWN','INTEREST_CONFIRMED','COMMERCIAL_REVIEW',
                   'CONTRACTED','SEASON_ACTIVE','DECLINED','EXPIRED')
    ),
    ADD CONSTRAINT chk_activation_campaign_session_state CHECK (
        status IN ('SETUP','READY','EXPIRED','DECLINED') OR first_session_id IS NOT NULL
    ),
    ADD CONSTRAINT chk_activation_campaign_completed_at CHECK (
        (status IN ('COMPLETED','OFFER_SHOWN','INTEREST_CONFIRMED','COMMERCIAL_REVIEW','CONTRACTED','SEASON_ACTIVE')
            AND completed_at IS NOT NULL)
        OR (status NOT IN ('COMPLETED','OFFER_SHOWN','INTEREST_CONFIRMED','COMMERCIAL_REVIEW','CONTRACTED','SEASON_ACTIVE')
            AND completed_at IS NULL)
    ),
    ADD CONSTRAINT chk_activation_campaign_interest_at CHECK (
        (status IN ('INTEREST_CONFIRMED','COMMERCIAL_REVIEW','CONTRACTED','SEASON_ACTIVE')
            AND interest_confirmed_at IS NOT NULL)
        OR (status NOT IN ('INTEREST_CONFIRMED','COMMERCIAL_REVIEW','CONTRACTED','SEASON_ACTIVE')
            AND interest_confirmed_at IS NULL)
    ),
    ADD CONSTRAINT chk_activation_campaign_contracted_at CHECK (
        (status IN ('CONTRACTED','SEASON_ACTIVE') AND contracted_at IS NOT NULL)
        OR (status NOT IN ('CONTRACTED','SEASON_ACTIVE') AND contracted_at IS NULL)
    ),
    ADD CONSTRAINT chk_activation_campaign_converted_at CHECK (
        (status = 'SEASON_ACTIVE' AND converted_at IS NOT NULL)
        OR (status <> 'SEASON_ACTIVE' AND converted_at IS NULL)
    );

DROP INDEX IF EXISTS ux_activation_campaign_open_per_settlement;
CREATE UNIQUE INDEX ux_activation_campaign_open_per_settlement
    ON activation_campaigns(settlement_id)
    WHERE status IN ('SETUP','READY','FIRST_RUN_ACTIVE','RESULT_READY','COMPLETED',
                     'OFFER_SHOWN','INTEREST_CONFIRMED','COMMERCIAL_REVIEW','CONTRACTED');
