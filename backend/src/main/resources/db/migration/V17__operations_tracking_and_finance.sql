-- SnowOps v10: operation aggregation, frozen road scope, telemetry quality and financial workflow.

CREATE TABLE work_operations (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_id uuid NOT NULL REFERENCES settlements(id) ON DELETE RESTRICT,
    weather_event_id uuid REFERENCES weather_events(id) ON DELETE RESTRICT,
    status varchar(40) NOT NULL DEFAULT 'PLANNED',
    reason varchar(1000) NOT NULL,
    started_at timestamptz,
    ended_at timestamptz,
    response_sla_minutes integer,
    season_budget_id uuid,
    planned_budget_kopecks bigint,
    created_by_username varchar(255) NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT chk_work_operation_times CHECK (ended_at IS NULL OR started_at IS NULL OR ended_at >= started_at),
    CONSTRAINT chk_work_operation_sla CHECK (response_sla_minutes IS NULL OR response_sla_minutes >= 0),
    CONSTRAINT chk_work_operation_budget CHECK (planned_budget_kopecks IS NULL OR planned_budget_kopecks >= 0)
);
CREATE INDEX idx_work_operations_settlement_created ON work_operations(settlement_id, created_at DESC);
CREATE INDEX idx_work_operations_weather ON work_operations(weather_event_id) WHERE weather_event_id IS NOT NULL;

ALTER TABLE work_sessions
    ADD COLUMN operation_id uuid REFERENCES work_operations(id) ON DELETE RESTRICT,
    ADD COLUMN coverage_recalc_requested_at timestamptz,
    ADD COLUMN coverage_recalculated_at timestamptz,
    ADD COLUMN last_gps_received_at timestamptz,
    ADD COLUMN gps_health_status varchar(40) NOT NULL DEFAULT 'UNKNOWN',
    ADD COLUMN night_rate_multiplier_bps integer NOT NULL DEFAULT 10000,
    ADD COLUMN tariff_snapshot_id uuid,
    ADD COLUMN version bigint NOT NULL DEFAULT 0;
CREATE INDEX idx_work_sessions_operation ON work_sessions(operation_id, created_at);
CREATE INDEX idx_work_sessions_coverage_dirty ON work_sessions(coverage_recalc_requested_at)
    WHERE coverage_recalc_requested_at IS NOT NULL;
ALTER TABLE work_sessions ADD CONSTRAINT chk_work_sessions_night_multiplier
    CHECK (night_rate_multiplier_bps BETWEEN 1000 AND 100000);

CREATE TABLE work_session_road_scope (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    work_session_id uuid NOT NULL REFERENCES work_sessions(id) ON DELETE RESTRICT,
    road_segment_id uuid NOT NULL REFERENCES road_segments(id) ON DELETE RESTRICT,
    road_name_snapshot varchar(255) NOT NULL,
    geometry_snapshot geometry(LineString,4326) NOT NULL,
    length_snapshot double precision NOT NULL,
    priority_snapshot varchar(40) NOT NULL,
    winter_active_snapshot boolean NOT NULL,
    plan_order integer,
    target_level varchar(40),
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uk_work_session_road_scope UNIQUE(work_session_id, road_segment_id),
    CONSTRAINT chk_work_session_road_scope_length CHECK (length_snapshot >= 0)
);
CREATE INDEX idx_work_session_road_scope_session ON work_session_road_scope(work_session_id, plan_order, road_name_snapshot);
CREATE INDEX idx_work_session_road_scope_geometry ON work_session_road_scope USING gist(geometry_snapshot);
CREATE INDEX idx_work_session_road_scope_geography ON work_session_road_scope USING gist((geometry_snapshot::geography));

-- Backfill immutable scope for all existing sessions.
INSERT INTO work_session_road_scope(
    work_session_id, road_segment_id, road_name_snapshot, geometry_snapshot,
    length_snapshot, priority_snapshot, winter_active_snapshot, plan_order, target_level
)
SELECT w.id, r.id, r.name, r.geometry, r.length_meters, r.priority, r.winter_active,
       cps.order_index, cps.target_level
FROM work_sessions w
JOIN road_segments r ON r.settlement_id = w.settlement_id
LEFT JOIN cleaning_plan_segments cps
       ON cps.plan_id = w.cleaning_plan_id AND cps.road_segment_id = r.id
WHERE (w.cleaning_plan_id IS NULL AND r.winter_active = true)
   OR (w.cleaning_plan_id IS NOT NULL AND cps.id IS NOT NULL)
ON CONFLICT (work_session_id, road_segment_id) DO NOTHING;

ALTER TABLE gps_points
    ADD COLUMN quality_status varchar(40) NOT NULL DEFAULT 'ACCEPTED',
    ADD COLUMN quality_reason varchar(1000),
    ADD COLUMN claimed_source varchar(40),
    ADD COLUMN server_received_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN derived_speed_mps double precision,
    ADD COLUMN assigned_road_segment_id uuid REFERENCES road_segments(id) ON DELETE RESTRICT,
    ADD COLUMN assignment_distance_m double precision,
    ADD COLUMN assignment_ambiguous boolean NOT NULL DEFAULT false,
    ADD COLUMN device_id varchar(255),
    ADD COLUMN signature_valid boolean,
    ADD COLUMN sequence_number bigint;
CREATE INDEX idx_gps_points_session_quality_time ON gps_points(work_session_id, quality_status, recorded_at);
CREATE INDEX idx_gps_points_assigned_road ON gps_points(work_session_id, assigned_road_segment_id, recorded_at)
    WHERE assigned_road_segment_id IS NOT NULL;
CREATE INDEX idx_gps_points_position_geography ON gps_points USING gist((position::geography));
CREATE INDEX idx_road_segments_geometry_geography ON road_segments USING gist((geometry::geography));

CREATE TABLE gps_batch_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    work_session_id uuid NOT NULL REFERENCES work_sessions(id) ON DELETE RESTRICT,
    received_at timestamptz NOT NULL DEFAULT now(),
    total_points integer NOT NULL,
    accepted_points integer NOT NULL,
    suspicious_points integer NOT NULL,
    rejected_points integer NOT NULL,
    source varchar(40) NOT NULL,
    client_batch_id varchar(120),
    remote_addr varchar(64),
    CONSTRAINT chk_gps_batch_counts CHECK (
        total_points >= 0 AND accepted_points >= 0 AND suspicious_points >= 0 AND rejected_points >= 0
        AND accepted_points + suspicious_points + rejected_points <= total_points
    )
);
CREATE INDEX idx_gps_batch_events_session_received ON gps_batch_events(work_session_id, received_at DESC);
CREATE UNIQUE INDEX uk_gps_batch_client_id ON gps_batch_events(work_session_id, client_batch_id)
    WHERE client_batch_id IS NOT NULL;

ALTER TABLE segment_coverages
    ADD COLUMN road_name_snapshot varchar(255),
    ADD COLUMN priority_snapshot varchar(40),
    ADD COLUMN automatic_status varchar(40),
    ADD COLUMN automatic_coverage_percent double precision,
    ADD COLUMN automatic_evidence_score double precision,
    ADD COLUMN final_status varchar(40),
    ADD COLUMN decision_source varchar(40) NOT NULL DEFAULT 'AUTOMATIC',
    ADD COLUMN override_reason varchar(1000),
    ADD COLUMN override_by varchar(255),
    ADD COLUMN override_at timestamptz,
    ADD COLUMN pass_count integer NOT NULL DEFAULT 0,
    ADD COLUMN longest_continuous_pass_meters double precision NOT NULL DEFAULT 0,
    ADD COLUMN ambiguous_points_count integer NOT NULL DEFAULT 0,
    ADD COLUMN suspicious_points_count integer NOT NULL DEFAULT 0,
    ADD COLUMN version bigint NOT NULL DEFAULT 0;
UPDATE segment_coverages sc
SET road_name_snapshot = r.name,
    priority_snapshot = r.priority,
    automatic_status = sc.coverage_status,
    automatic_coverage_percent = sc.coverage_percent,
    automatic_evidence_score = sc.evidence_score,
    final_status = sc.coverage_status,
    decision_source = CASE WHEN sc.manual_override THEN 'MANUAL' ELSE 'AUTOMATIC' END,
    override_reason = CASE WHEN sc.manual_override THEN sc.notes ELSE NULL END
FROM road_segments r
WHERE r.id = sc.road_segment_id;
ALTER TABLE segment_coverages
    ALTER COLUMN road_name_snapshot SET NOT NULL,
    ALTER COLUMN priority_snapshot SET NOT NULL,
    ALTER COLUMN automatic_status SET NOT NULL,
    ALTER COLUMN automatic_coverage_percent SET NOT NULL,
    ALTER COLUMN automatic_evidence_score SET NOT NULL,
    ALTER COLUMN final_status SET NOT NULL;

CREATE TABLE contractor_rates (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    contractor_id uuid NOT NULL REFERENCES contractors(id) ON DELETE RESTRICT,
    settlement_id uuid REFERENCES settlements(id) ON DELETE RESTRICT,
    valid_from timestamptz NOT NULL,
    valid_to timestamptz,
    billing_mode varchar(40) NOT NULL,
    hourly_rate_kopecks bigint NOT NULL DEFAULT 0,
    fixed_fee_kopecks bigint NOT NULL DEFAULT 0,
    min_billable_minutes integer NOT NULL DEFAULT 0,
    rounding_minutes integer NOT NULL DEFAULT 0,
    night_rate_multiplier_bps integer NOT NULL DEFAULT 10000,
    night_starts_at time NOT NULL DEFAULT '22:00',
    night_ends_at time NOT NULL DEFAULT '06:00',
    active boolean NOT NULL DEFAULT true,
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT chk_contractor_rate_period CHECK (valid_to IS NULL OR valid_to > valid_from),
    CONSTRAINT chk_contractor_rate_values CHECK (
        hourly_rate_kopecks >= 0 AND fixed_fee_kopecks >= 0 AND min_billable_minutes >= 0
        AND rounding_minutes >= 0 AND night_rate_multiplier_bps BETWEEN 1000 AND 100000
    )
);
CREATE INDEX idx_contractor_rates_lookup ON contractor_rates(contractor_id, settlement_id, valid_from DESC)
    WHERE active = true;
ALTER TABLE work_sessions ADD CONSTRAINT fk_work_sessions_tariff_snapshot
    FOREIGN KEY (tariff_snapshot_id) REFERENCES contractor_rates(id) ON DELETE RESTRICT;

CREATE TABLE season_budgets (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_id uuid NOT NULL REFERENCES settlements(id) ON DELETE RESTRICT,
    season_start date NOT NULL,
    season_end date NOT NULL,
    budget_kopecks bigint NOT NULL,
    warning_threshold_percent integer NOT NULL DEFAULT 80,
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uk_season_budget UNIQUE(settlement_id, season_start, season_end),
    CONSTRAINT chk_season_budget_dates CHECK (season_end >= season_start),
    CONSTRAINT chk_season_budget_amount CHECK (budget_kopecks >= 0),
    CONSTRAINT chk_season_budget_threshold CHECK (warning_threshold_percent BETWEEN 1 AND 100)
);
ALTER TABLE work_operations ADD CONSTRAINT fk_work_operations_season_budget
    FOREIGN KEY (season_budget_id) REFERENCES season_budgets(id) ON DELETE RESTRICT;

CREATE TABLE operation_materials (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    operation_id uuid NOT NULL REFERENCES work_operations(id) ON DELETE RESTRICT,
    work_session_id uuid REFERENCES work_sessions(id) ON DELETE RESTRICT,
    material_type varchar(40) NOT NULL,
    quantity numeric(18,3) NOT NULL,
    unit varchar(40) NOT NULL,
    unit_price_kopecks bigint,
    total_amount_kopecks bigint,
    comment varchar(1000),
    created_by varchar(255) NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT chk_operation_material_quantity CHECK (quantity > 0),
    CONSTRAINT chk_operation_material_money CHECK (
        (unit_price_kopecks IS NULL OR unit_price_kopecks >= 0)
        AND (total_amount_kopecks IS NULL OR total_amount_kopecks >= 0)
    )
);
CREATE INDEX idx_operation_materials_operation ON operation_materials(operation_id, created_at);

CREATE TABLE operation_incidents (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    operation_id uuid NOT NULL REFERENCES work_operations(id) ON DELETE RESTRICT,
    work_session_id uuid REFERENCES work_sessions(id) ON DELETE RESTRICT,
    incident_type varchar(40) NOT NULL,
    status varchar(40) NOT NULL DEFAULT 'OPEN',
    description varchar(2000) NOT NULL,
    position geometry(Point,4326),
    occurred_at timestamptz NOT NULL,
    resolved_at timestamptz,
    resolution varchar(2000),
    created_by varchar(255) NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT chk_operation_incident_resolution CHECK (resolved_at IS NULL OR resolved_at >= occurred_at)
);
CREATE INDEX idx_operation_incidents_operation ON operation_incidents(operation_id, status, occurred_at DESC);
CREATE INDEX idx_operation_incidents_position ON operation_incidents USING gist(position);

CREATE TABLE financial_disputes (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    work_session_id uuid NOT NULL REFERENCES work_sessions(id) ON DELETE RESTRICT,
    status varchar(40) NOT NULL DEFAULT 'OPEN',
    claimed_amount_kopecks bigint NOT NULL,
    raised_by varchar(255) NOT NULL,
    reason varchar(2000) NOT NULL,
    resolution varchar(2000),
    resolved_amount_kopecks bigint,
    resolved_by varchar(255),
    resolved_at timestamptz,
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT chk_financial_dispute_amounts CHECK (
        claimed_amount_kopecks >= 0 AND (resolved_amount_kopecks IS NULL OR resolved_amount_kopecks >= 0)
    )
);
CREATE INDEX idx_financial_disputes_session ON financial_disputes(work_session_id, created_at DESC);

ALTER TABLE cost_calculations
    ADD COLUMN night_minutes bigint NOT NULL DEFAULT 0,
    ADD COLUMN night_rate_multiplier_bps integer NOT NULL DEFAULT 10000,
    ADD COLUMN claim_status varchar(40) NOT NULL DEFAULT 'NOT_SUBMITTED',
    ADD COLUMN contractor_claimed_at timestamptz,
    ADD COLUMN contractor_claimed_by varchar(255),
    ADD COLUMN approval_delta_kopecks bigint,
    ADD COLUMN second_approval_required boolean NOT NULL DEFAULT false,
    ADD COLUMN second_approved_by varchar(255),
    ADD COLUMN second_approved_at timestamptz,
    ADD COLUMN version bigint NOT NULL DEFAULT 0;
ALTER TABLE cost_calculations ADD CONSTRAINT chk_cost_approved_semantics CHECK (
    (approval_status <> 'APPROVED')
    OR (approved_amount_kopecks = calculated_amount_kopecks AND adjustment_reason IS NULL)
);
ALTER TABLE cost_calculations ADD CONSTRAINT chk_cost_adjusted_semantics CHECK (
    (approval_status <> 'ADJUSTED')
    OR (approved_amount_kopecks IS NOT NULL AND approved_amount_kopecks <> calculated_amount_kopecks
        AND adjustment_reason IS NOT NULL AND btrim(adjustment_reason) <> '')
);
