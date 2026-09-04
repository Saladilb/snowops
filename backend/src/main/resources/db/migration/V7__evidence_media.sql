ALTER TABLE work_sessions
    ADD COLUMN media_capture_enabled boolean NOT NULL DEFAULT false,
    ADD COLUMN photo_interval_seconds integer NOT NULL DEFAULT 60,
    ADD COLUMN video_capture_enabled boolean NOT NULL DEFAULT false,
    ADD COLUMN video_clip_seconds integer NOT NULL DEFAULT 10,
    ADD COLUMN video_interval_seconds integer NOT NULL DEFAULT 60;

ALTER TABLE work_sessions
    ADD CONSTRAINT chk_photo_interval CHECK (photo_interval_seconds BETWEEN 30 AND 120),
    ADD CONSTRAINT chk_video_clip CHECK (video_clip_seconds BETWEEN 5 AND 30),
    ADD CONSTRAINT chk_video_interval CHECK (video_interval_seconds BETWEEN 30 AND 300);

CREATE TABLE evidence_media (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    work_session_id uuid NOT NULL REFERENCES work_sessions(id) ON DELETE CASCADE,
    road_segment_id uuid REFERENCES road_segments(id) ON DELETE SET NULL,
    vehicle_id uuid REFERENCES vehicles(id) ON DELETE SET NULL,
    media_type varchar(20) NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'PENDING',
    capture_source varchar(30) NOT NULL,
    captured_at timestamptz NOT NULL,
    position geometry(Point, 4326),
    accuracy_m double precision,
    duration_seconds integer,
    mime_type varchar(100) NOT NULL,
    size_bytes bigint NOT NULL,
    storage_key varchar(1000) NOT NULL UNIQUE,
    sha256 varchar(64) NOT NULL,
    public_visible boolean NOT NULL DEFAULT false,
    moderation_note varchar(1000),
    expires_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uk_evidence_session_sha UNIQUE(work_session_id, sha256),
    CONSTRAINT chk_evidence_size CHECK (size_bytes > 0),
    CONSTRAINT chk_evidence_duration CHECK (duration_seconds IS NULL OR duration_seconds >= 0)
);

CREATE INDEX idx_evidence_session_captured ON evidence_media(work_session_id, captured_at DESC);
CREATE INDEX idx_evidence_expiration ON evidence_media(status, expires_at);
CREATE INDEX idx_evidence_position ON evidence_media USING gist(position);

UPDATE work_sessions
SET media_capture_enabled = false,
    photo_interval_seconds = 60,
    video_capture_enabled = false,
    video_clip_seconds = 10,
    video_interval_seconds = 60
WHERE id = '50000000-0000-0000-0000-000000000003';
