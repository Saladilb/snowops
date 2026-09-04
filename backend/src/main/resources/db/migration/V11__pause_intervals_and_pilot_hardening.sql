CREATE TABLE work_session_pauses (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    work_session_id uuid NOT NULL REFERENCES work_sessions(id) ON DELETE CASCADE,
    started_at timestamptz NOT NULL,
    ended_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT chk_work_session_pauses_order CHECK (ended_at IS NULL OR ended_at >= started_at)
);
CREATE INDEX idx_work_session_pauses_session_time ON work_session_pauses(work_session_id, started_at, ended_at);

ALTER TABLE work_sessions
    ADD COLUMN cost_comment varchar(2000),
    ADD COLUMN coverage_frozen_at timestamptz,
    ADD COLUMN review_started_at timestamptz,
    ADD COLUMN published_at timestamptz;

ALTER TABLE reports
    ADD COLUMN disclaimer varchar(2000);

CREATE INDEX idx_work_sessions_status ON work_sessions(status);

ALTER TABLE segment_coverages
    ADD COLUMN manual_override boolean NOT NULL DEFAULT false;
CREATE INDEX idx_segment_coverages_manual_override ON segment_coverages(work_session_id, manual_override);
