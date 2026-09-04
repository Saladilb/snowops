ALTER TABLE work_sessions
    ADD COLUMN paused_started_at timestamptz,
    ADD COLUMN paused_seconds bigint NOT NULL DEFAULT 0;

ALTER TABLE work_sessions
    ADD CONSTRAINT chk_work_sessions_paused_seconds CHECK (paused_seconds >= 0);
