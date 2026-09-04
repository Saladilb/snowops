ALTER TABLE media_storage_objects
    ADD COLUMN IF NOT EXISTS storage_backend varchar(20) NOT NULL DEFAULT 'LOCAL';

CREATE INDEX IF NOT EXISTS idx_media_storage_objects_backend_status
    ON media_storage_objects(storage_backend, status, created_at);
