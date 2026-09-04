ALTER TABLE gps_batch_events
    ADD COLUMN payload_sha256 varchar(64),
    ADD COLUMN completed_at timestamptz;

UPDATE gps_batch_events
SET payload_sha256 = repeat('0', 64),
    completed_at = COALESCE(received_at, now())
WHERE payload_sha256 IS NULL;

ALTER TABLE gps_batch_events
    ALTER COLUMN payload_sha256 SET NOT NULL,
    ADD CONSTRAINT chk_gps_batch_payload_sha256 CHECK (payload_sha256 ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT chk_gps_batch_completion CHECK (completed_at IS NULL OR completed_at >= received_at);

CREATE INDEX idx_gps_batch_events_incomplete
    ON gps_batch_events(received_at)
    WHERE completed_at IS NULL;
