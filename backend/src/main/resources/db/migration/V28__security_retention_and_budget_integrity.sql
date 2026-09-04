-- Local v12 hardening: immediate cleanup support and race-safe season budget periods.

CREATE INDEX IF NOT EXISTS idx_driver_web_sessions_expires_cleanup
    ON driver_web_sessions(expires_at);

CREATE INDEX IF NOT EXISTS idx_driver_web_sessions_revoked_cleanup
    ON driver_web_sessions(revoked_at)
    WHERE revoked_at IS NOT NULL;

CREATE OR REPLACE FUNCTION prevent_season_budget_overlap() RETURNS trigger AS $$
BEGIN
    -- Serialize budgets for one settlement so concurrent inserts cannot pass the pre-check together.
    PERFORM pg_advisory_xact_lock(hashtextextended(NEW.settlement_id::text, 2801));
    IF EXISTS (
        SELECT 1 FROM season_budgets b
        WHERE b.settlement_id = NEW.settlement_id
          AND b.id <> NEW.id
          AND daterange(b.season_start, b.season_end, '[]')
              && daterange(NEW.season_start, NEW.season_end, '[]')
    ) THEN
        RAISE EXCEPTION 'season budget period overlaps an existing budget'
            USING ERRCODE = '23P01';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_season_budget_no_overlap ON season_budgets;
CREATE TRIGGER trg_season_budget_no_overlap
BEFORE INSERT OR UPDATE OF settlement_id, season_start, season_end ON season_budgets
FOR EACH ROW EXECUTE FUNCTION prevent_season_budget_overlap();
