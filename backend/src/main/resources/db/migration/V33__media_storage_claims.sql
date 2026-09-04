ALTER TABLE media_storage_objects
    ADD COLUMN claimed_by varchar(255),
    ADD COLUMN claimed_until timestamptz,
    ADD COLUMN attempts integer NOT NULL DEFAULT 0,
    ADD COLUMN next_attempt_at timestamptz NOT NULL DEFAULT now();

ALTER TABLE media_storage_objects
    ADD CONSTRAINT chk_media_storage_attempts CHECK (attempts >= 0);

CREATE INDEX idx_media_storage_claimable
    ON media_storage_objects(status, next_attempt_at, claimed_until, created_at)
    WHERE status IN ('STAGING', 'DELETE_PENDING');

COMMENT ON COLUMN media_storage_objects.claimed_until IS
    'Lease deadline for one reconciliation worker. Expired leases are reclaimable.';
