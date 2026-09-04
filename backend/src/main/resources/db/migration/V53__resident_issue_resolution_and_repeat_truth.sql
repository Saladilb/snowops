ALTER TABLE resident_issues
    ADD COLUMN IF NOT EXISTS public_resolution_comment varchar(1200) NULL,
    ADD COLUMN IF NOT EXISTS publication_review_required boolean NOT NULL DEFAULT false;

-- V52 copied raw legacy text into public fields. Revoke only values that are still
-- byte-for-byte equal to the private text; preserve manually redacted public copies.
UPDATE resident_issues
SET public_description = NULL,
    publication_review_required = true
WHERE public_description = description
  AND status IN ('CONFIRMED','PLANNED','IN_PROGRESS','RESOLVED');

-- Legacy photo publication could not be distinguished from an explicit moderation
-- decision in V52. Hide it conservatively, mark it for review, and provide a dedicated
-- publication-review workflow that also works for already closed issues.
UPDATE resident_issues
SET public_photo_visible = false,
    publication_review_required = true
WHERE public_photo_visible = true
  AND photo_storage_object_id IS NOT NULL;

UPDATE resident_issues
SET public_resolution_comment = CASE
        WHEN status = 'RESOLVED' AND public_resolution_comment IS NULL
            THEN 'Обращение закрыто управляющим.'
        WHEN status = 'REJECTED' AND public_resolution_comment IS NULL
            THEN 'Обращение проверено и не подтверждено.'
        ELSE public_resolution_comment
    END;

CREATE INDEX IF NOT EXISTS ix_work_sessions_relevant_road_recency
    ON work_sessions(settlement_id, status, ended_at DESC, created_at DESC);
