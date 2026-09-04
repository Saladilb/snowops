-- Public/season query acceleration and final integrity constraints.

CREATE TABLE season_aggregates (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_id uuid NOT NULL REFERENCES settlements(id) ON DELETE RESTRICT,
    season_start date NOT NULL,
    season_end date NOT NULL,
    published_sessions integer NOT NULL DEFAULT 0,
    completed_operations integer NOT NULL DEFAULT 0,
    total_billable_minutes bigint NOT NULL DEFAULT 0,
    total_calculated_amount_kopecks bigint NOT NULL DEFAULT 0,
    total_approved_amount_kopecks bigint NOT NULL DEFAULT 0,
    priority_coverage_percent double precision NOT NULL DEFAULT 0,
    residential_coverage_percent double precision NOT NULL DEFAULT 0,
    incident_count integer NOT NULL DEFAULT 0,
    last_recalculated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uk_season_aggregate UNIQUE(settlement_id, season_start, season_end),
    CONSTRAINT chk_season_aggregate_values CHECK (
        published_sessions >= 0 AND completed_operations >= 0 AND total_billable_minutes >= 0
        AND total_calculated_amount_kopecks >= 0 AND total_approved_amount_kopecks >= 0
        AND priority_coverage_percent BETWEEN 0 AND 100
        AND residential_coverage_percent BETWEEN 0 AND 100 AND incident_count >= 0
    )
);
CREATE INDEX idx_season_aggregates_settlement ON season_aggregates(settlement_id, season_end DESC);

CREATE INDEX idx_reports_public_current ON reports(work_session_id, published_at DESC)
    WHERE type = 'PUBLIC' AND status = 'PUBLISHED' AND replaced_by_report_id IS NULL AND revoked_at IS NULL;
CREATE INDEX idx_cost_calculations_approved ON cost_calculations(approval_status, updated_at DESC);
CREATE INDEX idx_operation_sessions_status ON work_sessions(operation_id, status) WHERE operation_id IS NOT NULL;
CREATE INDEX idx_financial_disputes_open ON financial_disputes(status, created_at) WHERE status = 'OPEN';
CREATE INDEX idx_media_storage_reconcile ON media_storage_objects(status, created_at)
    WHERE status IN ('STAGING', 'DELETE_PENDING', 'ORPHANED');

ALTER TABLE reports DROP CONSTRAINT IF EXISTS chk_published_report_snapshot;
ALTER TABLE reports ADD CONSTRAINT chk_published_report_snapshot CHECK (
    status <> 'PUBLISHED'
    OR (published_at IS NOT NULL AND published_by IS NOT NULL
        AND (report_snapshot_id IS NOT NULL OR (snapshot_json IS NOT NULL AND snapshot_sha256 IS NOT NULL)))
) NOT VALID;

ALTER TABLE work_session_road_scope
    ADD CONSTRAINT chk_scope_geometry_valid CHECK (ST_IsValid(geometry_snapshot)) NOT VALID;
