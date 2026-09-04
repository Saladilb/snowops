CREATE EXTENSION IF NOT EXISTS postgis;
CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE organizations (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    name varchar(255) NOT NULL,
    type varchar(40) NOT NULL,
    legal_name varchar(255),
    inn varchar(32),
    contact_name varchar(255),
    contact_phone varchar(64),
    contact_email varchar(255),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE settlements (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES organizations(id),
    name varchar(255) NOT NULL,
    address_text varchar(500),
    region varchar(255),
    city_or_district varchar(255),
    timezone varchar(64) NOT NULL DEFAULT 'Europe/Moscow',
    map_center_lat double precision NOT NULL,
    map_center_lon double precision NOT NULL,
    map_zoom integer NOT NULL DEFAULT 15,
    public_slug varchar(120) NOT NULL UNIQUE,
    public_enabled boolean NOT NULL DEFAULT false,
    homes_count integer,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE road_segments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_id uuid NOT NULL REFERENCES settlements(id) ON DELETE CASCADE,
    name varchar(255) NOT NULL,
    geometry geometry(LineString, 4326) NOT NULL,
    length_meters double precision NOT NULL,
    priority varchar(40) NOT NULL,
    winter_active boolean NOT NULL DEFAULT true,
    notes varchar(1000),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_road_segments_settlement ON road_segments(settlement_id);
CREATE INDEX idx_road_segments_geometry ON road_segments USING gist(geometry);

CREATE TABLE contractors (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES organizations(id),
    name varchar(255) NOT NULL,
    contact_name varchar(255),
    phone varchar(64),
    notes varchar(1000),
    default_hourly_rate_kopecks bigint NOT NULL DEFAULT 0,
    min_billable_minutes integer NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE vehicles (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    contractor_id uuid REFERENCES contractors(id),
    settlement_id uuid REFERENCES settlements(id) ON DELETE SET NULL,
    name varchar(255) NOT NULL,
    type varchar(40) NOT NULL,
    plate_number varchar(32),
    gps_source_type varchar(40) NOT NULL,
    notes varchar(1000),
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE weather_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_id uuid NOT NULL REFERENCES settlements(id) ON DELETE CASCADE,
    type varchar(40) NOT NULL,
    source varchar(40) NOT NULL,
    started_at timestamptz NOT NULL,
    ended_at timestamptz,
    forecast_text varchar(2000),
    fact_text varchar(2000),
    snow_depth_cm double precision,
    precipitation_mm double precision,
    temperature_c double precision,
    wind_mps double precision,
    comment varchar(2000),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_weather_events_settlement_started ON weather_events(settlement_id, started_at DESC);

CREATE TABLE cleaning_plans (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_id uuid NOT NULL REFERENCES settlements(id) ON DELETE CASCADE,
    name varchar(255) NOT NULL,
    description varchar(2000),
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE cleaning_plan_segments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    plan_id uuid NOT NULL REFERENCES cleaning_plans(id) ON DELETE CASCADE,
    road_segment_id uuid NOT NULL REFERENCES road_segments(id) ON DELETE CASCADE,
    order_index integer,
    required boolean NOT NULL DEFAULT true,
    target_level varchar(40) NOT NULL,
    notes varchar(1000),
    CONSTRAINT uk_plan_road UNIQUE(plan_id, road_segment_id)
);

CREATE TABLE work_sessions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_id uuid NOT NULL REFERENCES settlements(id) ON DELETE CASCADE,
    weather_event_id uuid REFERENCES weather_events(id),
    cleaning_plan_id uuid REFERENCES cleaning_plans(id),
    contractor_id uuid REFERENCES contractors(id),
    vehicle_id uuid REFERENCES vehicles(id),
    driver_name varchar(255),
    status varchar(40) NOT NULL,
    reason varchar(1000) NOT NULL,
    started_at timestamptz,
    ended_at timestamptz,
    hourly_rate_kopecks bigint NOT NULL,
    min_billable_minutes integer NOT NULL DEFAULT 0,
    planned_comment varchar(2000),
    driver_comment varchar(2000),
    admin_comment varchar(2000),
    public_comment varchar(2000),
    created_by_username varchar(255) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_work_sessions_settlement_created ON work_sessions(settlement_id, created_at DESC);

CREATE TABLE gps_points (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    work_session_id uuid NOT NULL REFERENCES work_sessions(id) ON DELETE CASCADE,
    vehicle_id uuid REFERENCES vehicles(id),
    recorded_at timestamptz NOT NULL,
    position geometry(Point, 4326) NOT NULL,
    accuracy_m double precision,
    speed_mps double precision,
    heading_deg double precision,
    battery_level double precision,
    source varchar(40) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_gps_points_session_recorded ON gps_points(work_session_id, recorded_at);
CREATE INDEX idx_gps_points_position ON gps_points USING gist(position);

CREATE TABLE segment_coverages (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    work_session_id uuid NOT NULL REFERENCES work_sessions(id) ON DELETE CASCADE,
    road_segment_id uuid NOT NULL REFERENCES road_segments(id) ON DELETE CASCADE,
    coverage_status varchar(40) NOT NULL,
    coverage_percent double precision NOT NULL DEFAULT 0,
    first_seen_at timestamptz,
    last_seen_at timestamptz,
    gps_points_count integer NOT NULL DEFAULT 0,
    evidence_score double precision NOT NULL DEFAULT 0,
    notes varchar(2000),
    calculated_at timestamptz NOT NULL,
    CONSTRAINT uk_session_road_coverage UNIQUE(work_session_id, road_segment_id)
);

CREATE TABLE cost_calculations (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    work_session_id uuid NOT NULL UNIQUE REFERENCES work_sessions(id) ON DELETE CASCADE,
    started_at timestamptz NOT NULL,
    ended_at timestamptz NOT NULL,
    total_minutes bigint NOT NULL,
    active_movement_minutes bigint NOT NULL,
    stopped_minutes bigint NOT NULL,
    billable_minutes bigint NOT NULL,
    hourly_rate_kopecks bigint NOT NULL,
    min_billable_minutes integer NOT NULL,
    calculated_amount_kopecks bigint NOT NULL,
    contractor_claimed_amount_kopecks bigint,
    approved_amount_kopecks bigint,
    approval_status varchar(40) NOT NULL,
    comment varchar(2000),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE reports (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    work_session_id uuid NOT NULL REFERENCES work_sessions(id) ON DELETE CASCADE,
    type varchar(40) NOT NULL,
    status varchar(40) NOT NULL,
    title varchar(500) NOT NULL,
    summary text NOT NULL,
    public_url varchar(500),
    generated_at timestamptz NOT NULL,
    published_at timestamptz,
    CONSTRAINT uk_session_report_type UNIQUE(work_session_id, type)
);

