-- Product scorecard refreshes a bounded 30-day cohort every few seconds.
-- Keep the query index-backed without coupling business metrics to a particular settlement.
CREATE INDEX IF NOT EXISTS idx_work_sessions_ended_at
    ON work_sessions(ended_at DESC)
    WHERE ended_at IS NOT NULL;
