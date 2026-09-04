ALTER TABLE work_sessions
    ADD COLUMN coverage_recalc_generation bigint NOT NULL DEFAULT 0;

ALTER TABLE work_sessions
    ADD CONSTRAINT chk_work_sessions_coverage_recalc_generation
        CHECK (coverage_recalc_generation >= 0);

COMMENT ON COLUMN work_sessions.coverage_recalc_generation IS
    'Monotonic generation advanced for every accepted GPS batch. A coverage worker clears the dirty flag only when its claimed generation is still current.';
