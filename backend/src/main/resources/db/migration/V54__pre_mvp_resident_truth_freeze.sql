-- SnowOps v42: final static resident-truth stabilization before pre-MVP runtime gate.
CREATE INDEX IF NOT EXISTS ix_resident_issues_publication_review
    ON resident_issues(settlement_id, publication_review_required, updated_at DESC)
    WHERE publication_review_required = true;

-- Even historically inconsistent data must not allow two active paid-season campaigns.
CREATE UNIQUE INDEX IF NOT EXISTS ux_activation_campaign_season_active_per_settlement
    ON activation_campaigns(settlement_id)
    WHERE status = 'SEASON_ACTIVE';
