ALTER TABLE settlements
    ADD COLUMN IF NOT EXISTS public_visibility_profile varchar(40) NOT NULL DEFAULT 'STATUS_ONLY',
    ADD COLUMN IF NOT EXISTS public_compact_default boolean NOT NULL DEFAULT true;

ALTER TABLE settlements
    ADD CONSTRAINT chk_settlements_public_visibility_profile
    CHECK (public_visibility_profile IN ('STATUS_ONLY','STATUS_EVIDENCE','STATUS_FINANCE','FULL'));

CREATE TABLE resident_issues (
    id uuid PRIMARY KEY,
    settlement_id uuid NOT NULL REFERENCES settlements(id),
    road_segment_id uuid NULL REFERENCES road_segments(id),
    linked_work_session_id uuid NULL REFERENCES work_sessions(id),
    repeat_session_id uuid NULL REFERENCES work_sessions(id),
    photo_storage_object_id uuid NULL REFERENCES media_storage_objects(id),
    public_code varchar(20) NOT NULL UNIQUE,
    issue_type varchar(40) NOT NULL,
    status varchar(40) NOT NULL,
    description varchar(1200) NOT NULL,
    resolution_comment varchar(1200) NULL,
    support_count integer NOT NULL DEFAULT 1,
    photo_mime_type varchar(100) NULL,
    photo_size_bytes bigint NULL,
    resolved_at timestamptz NULL,
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT chk_resident_issue_type CHECK (
        issue_type IN ('NOT_CLEANED','SNOW_BANK','BLOCKED_ACCESS','SLIPPERY','PROPERTY_DAMAGE','OTHER')
    ),
    CONSTRAINT chk_resident_issue_status CHECK (
        status IN ('NEW','CONFIRMED','PLANNED','IN_PROGRESS','RESOLVED','REJECTED','DUPLICATE')
    ),
    CONSTRAINT chk_resident_issue_support_count CHECK (support_count >= 1),
    CONSTRAINT chk_resident_issue_resolution CHECK (
        (status = 'RESOLVED' AND resolved_at IS NOT NULL)
        OR (status <> 'RESOLVED' AND resolved_at IS NULL)
    ),
    CONSTRAINT chk_resident_issue_photo CHECK (
        (photo_storage_object_id IS NULL AND photo_mime_type IS NULL AND photo_size_bytes IS NULL)
        OR (photo_storage_object_id IS NOT NULL AND photo_mime_type IS NOT NULL AND photo_size_bytes > 0)
    )
);

CREATE INDEX ix_resident_issues_settlement_status_created
    ON resident_issues(settlement_id, status, created_at DESC);
CREATE INDEX ix_resident_issues_road_open
    ON resident_issues(settlement_id, road_segment_id, issue_type, created_at DESC)
    WHERE status IN ('NEW','CONFIRMED','PLANNED','IN_PROGRESS');
CREATE INDEX ix_resident_issues_repeat_session
    ON resident_issues(repeat_session_id)
    WHERE repeat_session_id IS NOT NULL;
