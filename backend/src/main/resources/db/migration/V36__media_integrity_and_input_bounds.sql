-- One evidence row owns one storage object. Ambiguous ownership would make retention and
-- integrity metadata nondeterministic, so fail before attempting a backfill.
DO $$
BEGIN
    IF EXISTS (
        SELECT storage_object_id
          FROM evidence_media
         WHERE storage_object_id IS NOT NULL
         GROUP BY storage_object_id
        HAVING count(*) > 1
    ) THEN
        RAISE EXCEPTION 'SnowOps evidence contains duplicated media storage ownership';
    END IF;
END;
$$;

CREATE UNIQUE INDEX IF NOT EXISTS uk_evidence_storage_object
    ON evidence_media(storage_object_id)
    WHERE storage_object_id IS NOT NULL;

-- Bind every storage object to verifiable content metadata before it can become READY.
UPDATE media_storage_objects storage
   SET expected_sha256 = evidence.sha256,
       expected_size_bytes = evidence.size_bytes
  FROM evidence_media evidence
 WHERE evidence.storage_object_id = storage.id
   AND (storage.expected_sha256 IS NULL OR storage.expected_size_bytes IS NULL);

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM media_storage_objects
         WHERE expected_sha256 IS NULL
            OR expected_sha256 !~ '^[0-9a-fA-F]{64}$'
            OR expected_size_bytes IS NULL
            OR expected_size_bytes < 0
    ) THEN
        RAISE EXCEPTION 'SnowOps media storage contains objects without valid integrity metadata';
    END IF;
    IF EXISTS (
        SELECT 1
          FROM media_storage_objects storage
          JOIN evidence_media evidence ON evidence.storage_object_id = storage.id
         WHERE lower(storage.expected_sha256) <> lower(evidence.sha256)
            OR storage.expected_size_bytes <> evidence.size_bytes
    ) THEN
        RAISE EXCEPTION 'SnowOps media storage integrity metadata conflicts with evidence rows';
    END IF;
END;
$$;

ALTER TABLE media_storage_objects
    ALTER COLUMN expected_sha256 SET NOT NULL,
    ALTER COLUMN expected_size_bytes SET NOT NULL;

ALTER TABLE media_storage_objects
    DROP CONSTRAINT IF EXISTS chk_media_storage_sha256,
    ADD CONSTRAINT chk_media_storage_sha256 CHECK (expected_sha256 ~ '^[0-9a-fA-F]{64}$'),
    DROP CONSTRAINT IF EXISTS chk_media_storage_size,
    ADD CONSTRAINT chk_media_storage_size CHECK (expected_size_bytes >= 0);

-- Material values are already validated by the API; keep the database boundary equally strict.
ALTER TABLE operation_materials
    DROP CONSTRAINT IF EXISTS chk_operation_material_quantity_limit,
    ADD CONSTRAINT chk_operation_material_quantity_limit CHECK (quantity <= 1000000000.000),
    DROP CONSTRAINT IF EXISTS chk_operation_material_total_limit,
    ADD CONSTRAINT chk_operation_material_total_limit CHECK (
        unit_price_kopecks IS NULL OR unit_price_kopecks <= 1000000000000
    ),
    ADD CONSTRAINT chk_operation_material_total_amount_limit CHECK (
        total_amount_kopecks IS NULL OR total_amount_kopecks <= 1000000000000
    );

-- Operational history must not disappear through parent cascades, even when SQL is run outside the application.
ALTER TABLE work_sessions DROP CONSTRAINT IF EXISTS work_sessions_settlement_id_fkey;
ALTER TABLE work_sessions ADD CONSTRAINT work_sessions_settlement_id_fkey
    FOREIGN KEY (settlement_id) REFERENCES settlements(id) ON DELETE RESTRICT;
ALTER TABLE gps_points DROP CONSTRAINT IF EXISTS gps_points_work_session_id_fkey;
ALTER TABLE gps_points ADD CONSTRAINT gps_points_work_session_id_fkey
    FOREIGN KEY (work_session_id) REFERENCES work_sessions(id) ON DELETE RESTRICT;
ALTER TABLE work_session_pauses DROP CONSTRAINT IF EXISTS work_session_pauses_work_session_id_fkey;
ALTER TABLE work_session_pauses ADD CONSTRAINT work_session_pauses_work_session_id_fkey
    FOREIGN KEY (work_session_id) REFERENCES work_sessions(id) ON DELETE RESTRICT;
ALTER TABLE evidence_media DROP CONSTRAINT IF EXISTS evidence_media_work_session_id_fkey;
ALTER TABLE evidence_media ADD CONSTRAINT evidence_media_work_session_id_fkey
    FOREIGN KEY (work_session_id) REFERENCES work_sessions(id) ON DELETE RESTRICT;
