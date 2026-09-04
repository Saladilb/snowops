-- Local hardening pass: fully frozen report scope, telemetry replay/trust and worker claiming.

ALTER TABLE work_session_road_scope
    ADD COLUMN plan_required_snapshot boolean,
    ADD COLUMN plan_notes_snapshot varchar(2000);

UPDATE work_session_road_scope scope
SET plan_required_snapshot = cps.required,
    plan_notes_snapshot = cps.notes
FROM work_sessions ws
JOIN cleaning_plan_segments cps
  ON cps.plan_id = ws.cleaning_plan_id
WHERE ws.id = scope.work_session_id
  AND cps.road_segment_id = scope.road_segment_id;

ALTER TABLE gps_points
    ADD COLUMN trust_level varchar(40) NOT NULL DEFAULT 'BROWSER_WEAK';

ALTER TABLE segment_coverages
    ADD COLUMN trusted_points_count integer NOT NULL DEFAULT 0,
    ADD COLUMN weak_points_count integer NOT NULL DEFAULT 0;

CREATE TABLE telemetry_device_sequences (
    work_session_id uuid NOT NULL REFERENCES work_sessions(id) ON DELETE RESTRICT,
    device_id varchar(255) NOT NULL,
    last_sequence_number bigint NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (work_session_id, device_id),
    CONSTRAINT chk_telemetry_sequence_non_negative CHECK (last_sequence_number >= 0)
);

CREATE INDEX idx_gps_points_session_device_sequence
    ON gps_points(work_session_id, device_id, sequence_number)
    WHERE device_id IS NOT NULL AND sequence_number IS NOT NULL;

ALTER TABLE notification_outbox
    ADD COLUMN claimed_by varchar(255),
    ADD COLUMN claimed_until timestamptz,
    ADD COLUMN idempotency_key varchar(255);

CREATE UNIQUE INDEX uk_notification_outbox_idempotency
    ON notification_outbox(idempotency_key)
    WHERE idempotency_key IS NOT NULL;
CREATE INDEX idx_notification_outbox_claimable
    ON notification_outbox(status, next_attempt_at, claimed_until)
    WHERE status IN ('PENDING', 'RETRY');

ALTER TABLE work_sessions
    ADD COLUMN cleaning_plan_name_snapshot varchar(255),
    ADD COLUMN cleaning_plan_description_snapshot varchar(2000),
    ADD COLUMN contractor_name_snapshot varchar(255),
    ADD COLUMN vehicle_name_snapshot varchar(255),
    ADD COLUMN vehicle_plate_snapshot varchar(32),
    ADD COLUMN coverage_claimed_by varchar(255),
    ADD COLUMN coverage_claimed_until timestamptz;

UPDATE work_sessions ws
SET cleaning_plan_name_snapshot = p.name,
    cleaning_plan_description_snapshot = p.description
FROM cleaning_plans p
WHERE p.id = ws.cleaning_plan_id;

UPDATE work_sessions ws
SET contractor_name_snapshot = c.name
FROM contractors c
WHERE c.id = ws.contractor_id;

UPDATE work_sessions ws
SET vehicle_name_snapshot = v.name,
    vehicle_plate_snapshot = v.plate_number
FROM vehicles v
WHERE v.id = ws.vehicle_id;
CREATE INDEX idx_work_sessions_coverage_claimable
    ON work_sessions(coverage_recalc_requested_at, coverage_claimed_until)
    WHERE coverage_recalc_requested_at IS NOT NULL;

-- Do not allow overlapping active rates with the same specificity. The advisory
-- transaction lock closes the race between concurrent inserts without requiring btree_gist.
CREATE OR REPLACE FUNCTION prevent_contractor_rate_overlap() RETURNS trigger AS $$
DECLARE
    lock_key bigint;
BEGIN
    IF NOT NEW.active THEN
        RETURN NEW;
    END IF;
    lock_key := hashtextextended(NEW.contractor_id::text || ':' || COALESCE(NEW.settlement_id::text, 'GLOBAL'), 0);
    PERFORM pg_advisory_xact_lock(lock_key);
    IF EXISTS (
        SELECT 1 FROM contractor_rates r
        WHERE r.id <> NEW.id
          AND r.contractor_id = NEW.contractor_id
          AND COALESCE(r.settlement_id, '00000000-0000-0000-0000-000000000000'::uuid)
              = COALESCE(NEW.settlement_id, '00000000-0000-0000-0000-000000000000'::uuid)
          AND r.active = true
          AND tstzrange(r.valid_from, COALESCE(r.valid_to, 'infinity'::timestamptz), '[)')
              && tstzrange(NEW.valid_from, COALESCE(NEW.valid_to, 'infinity'::timestamptz), '[)')
    ) THEN
        RAISE EXCEPTION 'active contractor rate period overlaps an existing rate'
            USING ERRCODE = '23P01';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_contractor_rate_no_overlap
BEFORE INSERT OR UPDATE OF contractor_id, settlement_id, valid_from, valid_to, active
ON contractor_rates
FOR EACH ROW EXECUTE FUNCTION prevent_contractor_rate_overlap();
