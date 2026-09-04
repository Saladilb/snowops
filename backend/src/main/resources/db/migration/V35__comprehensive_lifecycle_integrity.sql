-- v20 comprehensive lifecycle integrity.
-- Financial approvals are bound to the exact calculated basis that was reviewed.
ALTER TABLE cost_calculations
    ADD COLUMN IF NOT EXISTS approval_basis_calculated_kopecks bigint;

UPDATE cost_calculations
SET approval_basis_calculated_kopecks = calculated_amount_kopecks
WHERE approval_basis_calculated_kopecks IS NULL
  AND (approval_status IN ('APPROVED', 'ADJUSTED')
       OR (approval_status = 'PENDING_REVIEW' AND second_approval_required = true));

ALTER TABLE cost_calculations DROP CONSTRAINT IF EXISTS chk_cost_approval_basis;
ALTER TABLE cost_calculations ADD CONSTRAINT chk_cost_approval_basis CHECK (
    approval_basis_calculated_kopecks IS NULL OR approval_basis_calculated_kopecks >= 0
);
ALTER TABLE cost_calculations DROP CONSTRAINT IF EXISTS chk_cost_final_approval_has_basis;
ALTER TABLE cost_calculations ADD CONSTRAINT chk_cost_final_approval_has_basis CHECK (
    (approval_status NOT IN ('APPROVED', 'ADJUSTED') AND second_approval_required = false)
    OR approval_basis_calculated_kopecks IS NOT NULL
);

-- OPEN disputes belong to the contractor window. A two-person decision is already
-- an administrative review and may therefore coexist with a REVIEWED session.
CREATE OR REPLACE FUNCTION snowops_guard_active_financial_dispute()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    session_status varchar(40);
BEGIN
    IF NEW.status IN ('OPEN', 'PENDING_SECOND_APPROVAL') THEN
        SELECT status INTO session_status FROM work_sessions WHERE id = NEW.work_session_id;
        IF session_status IS NULL THEN
            RAISE EXCEPTION 'Financial dispute work session does not exist';
        END IF;
        IF NEW.status = 'OPEN' AND session_status <> 'COMPLETED' THEN
            RAISE EXCEPTION 'Open financial disputes are allowed only for completed sessions before review';
        END IF;
        IF NEW.status = 'PENDING_SECOND_APPROVAL' AND session_status NOT IN ('COMPLETED', 'REVIEWED') THEN
            RAISE EXCEPTION 'Pending second approval requires a completed or reviewed session';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION snowops_guard_session_financial_review()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status = 'REVIEWED'
       AND NEW.status IS DISTINCT FROM OLD.status
       AND EXISTS (
           SELECT 1 FROM financial_disputes d
           WHERE d.work_session_id = NEW.id AND d.status = 'OPEN'
       ) THEN
        RAISE EXCEPTION 'Work session cannot be reviewed with an open financial dispute';
    END IF;
    IF NEW.status = 'PUBLISHED'
       AND NEW.status IS DISTINCT FROM OLD.status
       AND EXISTS (
           SELECT 1 FROM financial_disputes d
           WHERE d.work_session_id = NEW.id
             AND d.status IN ('OPEN', 'PENDING_SECOND_APPROVAL')
       ) THEN
        RAISE EXCEPTION 'Work session cannot be published with an active financial dispute';
    END IF;
    RETURN NEW;
END;
$$;

-- Coverage is evidence-derived and must stop changing once administrative review starts.
CREATE OR REPLACE FUNCTION snowops_prevent_reviewed_coverage_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    old_parent_status varchar(40);
    new_parent_status varchar(40);
BEGIN
    IF TG_OP <> 'INSERT' THEN
        SELECT status INTO old_parent_status FROM work_sessions WHERE id = OLD.work_session_id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        SELECT status INTO new_parent_status FROM work_sessions WHERE id = NEW.work_session_id;
    END IF;
    IF old_parent_status IN ('REVIEWED', 'PUBLISHED')
       OR new_parent_status IN ('REVIEWED', 'PUBLISHED') THEN
        RAISE EXCEPTION 'Reviewed SnowOps coverage history is immutable';
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_segment_coverages_immutable_after_publish ON segment_coverages;
CREATE TRIGGER trg_segment_coverages_immutable_after_publish
BEFORE INSERT OR UPDATE OR DELETE ON segment_coverages
FOR EACH ROW EXECUTE FUNCTION snowops_prevent_reviewed_coverage_mutation();

-- A second approver may update approval metadata on REVIEWED sessions, but the
-- measured/billed basis and contractor claim that decision refers to are frozen.
CREATE OR REPLACE FUNCTION snowops_prevent_reviewed_cost_basis_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    old_parent_status varchar(40);
    new_parent_status varchar(40);
BEGIN
    IF TG_OP <> 'INSERT' THEN
        SELECT status INTO old_parent_status FROM work_sessions WHERE id = OLD.work_session_id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        SELECT status INTO new_parent_status FROM work_sessions WHERE id = NEW.work_session_id;
    END IF;
    IF old_parent_status = 'PUBLISHED' OR new_parent_status = 'PUBLISHED' THEN
        RAISE EXCEPTION 'Published SnowOps financial history is immutable';
    END IF;
    IF old_parent_status = 'REVIEWED' OR new_parent_status = 'REVIEWED' THEN
        IF TG_OP <> 'UPDATE' OR OLD.work_session_id IS DISTINCT FROM NEW.work_session_id THEN
            RAISE EXCEPTION 'Reviewed SnowOps financial basis is immutable';
        END IF;
        IF ROW(
            NEW.started_at, NEW.ended_at, NEW.total_minutes,
            NEW.active_movement_minutes, NEW.stopped_minutes, NEW.billable_minutes,
            NEW.hourly_rate_kopecks, NEW.min_billable_minutes, NEW.billing_mode,
            NEW.fixed_fee_kopecks, NEW.rounding_minutes, NEW.calculated_amount_kopecks,
            NEW.contractor_claimed_amount_kopecks, NEW.comment, NEW.night_minutes,
            NEW.night_rate_multiplier_bps, NEW.contractor_claimed_at, NEW.contractor_claimed_by
        ) IS DISTINCT FROM ROW(
            OLD.started_at, OLD.ended_at, OLD.total_minutes,
            OLD.active_movement_minutes, OLD.stopped_minutes, OLD.billable_minutes,
            OLD.hourly_rate_kopecks, OLD.min_billable_minutes, OLD.billing_mode,
            OLD.fixed_fee_kopecks, OLD.rounding_minutes, OLD.calculated_amount_kopecks,
            OLD.contractor_claimed_amount_kopecks, OLD.comment, OLD.night_minutes,
            OLD.night_rate_multiplier_bps, OLD.contractor_claimed_at, OLD.contractor_claimed_by
        ) THEN
            RAISE EXCEPTION 'Reviewed SnowOps calculated financial basis is immutable';
        END IF;
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_cost_calculations_immutable_after_publish ON cost_calculations;
CREATE TRIGGER trg_cost_calculations_immutable_after_publish
BEFORE INSERT OR UPDATE OR DELETE ON cost_calculations
FOR EACH ROW EXECUTE FUNCTION snowops_prevent_reviewed_cost_basis_mutation();

-- Existing v19 rows may already contain a final financial decision while the
-- parent session is still COMPLETED. Move clean rows into the frozen review state.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1
          FROM work_sessions w
          JOIN cost_calculations c ON c.work_session_id = w.id
         WHERE w.status = 'COMPLETED'
           AND w.coverage_recalc_requested_at IS NOT NULL
           AND (c.approval_status IN ('APPROVED','ADJUSTED')
                OR (c.approval_status = 'PENDING_REVIEW' AND c.second_approval_required = true))
    ) THEN
        RAISE EXCEPTION 'V35 cannot freeze financial decisions while coverage recalculation is pending; drain coverage workers first';
    END IF;
END;
$$;

UPDATE work_sessions w
   SET status = 'REVIEWED'
  FROM cost_calculations c
 WHERE c.work_session_id = w.id
   AND w.status = 'COMPLETED'
   AND w.coverage_recalc_requested_at IS NULL
   AND (c.approval_status IN ('APPROVED','ADJUSTED')
        OR (c.approval_status = 'PENDING_REVIEW' AND c.second_approval_required = true));

-- Repair operation status/timestamps accumulated by older read-time synchronization.
WITH incident_stats AS (
    SELECT operation_id, count(*) FILTER (WHERE status = 'OPEN') AS open_incidents
      FROM operation_incidents
     GROUP BY operation_id
), stats AS (
    SELECT o.id,
           count(w.id) AS total,
           count(*) FILTER (WHERE w.status = 'CANCELLED') AS cancelled,
           count(*) FILTER (WHERE w.status IN ('ACTIVE', 'PAUSED')) AS active,
           count(*) FILTER (WHERE w.status = 'PUBLISHED') AS published,
           count(*) FILTER (WHERE w.status = 'PUBLISHED' AND EXISTS (
               SELECT 1 FROM reports r
                WHERE r.work_session_id = w.id
                  AND r.type = 'PUBLIC'
                  AND r.status IN ('PUBLISHED','ARCHIVED')
                  AND r.replaced_by_report_id IS NULL
                  AND r.revoked_at IS NULL
           )) AS finalized_published,
           count(*) FILTER (WHERE w.status = 'REVIEWED') AS reviewed,
           count(*) FILTER (WHERE w.status = 'COMPLETED') AS completed,
           count(*) FILTER (WHERE w.started_at IS NOT NULL) AS started,
           min(w.started_at) AS first_started_at,
           max(w.ended_at) AS last_ended_at,
           coalesce(i.open_incidents, 0) AS open_incidents
      FROM work_operations o
      LEFT JOIN work_sessions w ON w.operation_id = o.id
      LEFT JOIN incident_stats i ON i.operation_id = o.id
     GROUP BY o.id, i.open_incidents
), derived AS (
    SELECT id, first_started_at,
           CASE
             WHEN total = 0 THEN 'PLANNED'
             WHEN cancelled = total THEN 'CANCELLED'
             WHEN active > 0 THEN 'ACTIVE'
             WHEN finalized_published + cancelled = total AND open_incidents = 0 THEN 'PUBLISHED'
             WHEN published + cancelled = total THEN 'REVIEWED'
             WHEN reviewed + published + cancelled = total THEN 'REVIEWED'
             WHEN completed + reviewed + published + cancelled = total THEN 'COMPLETED'
             WHEN started > 0 THEN 'ACTIVE'
             ELSE 'PLANNED'
           END AS derived_status,
           last_ended_at
      FROM stats
)
UPDATE work_operations o
   SET status = d.derived_status,
       started_at = d.first_started_at,
       ended_at = CASE WHEN d.derived_status IN ('COMPLETED','REVIEWED','PUBLISHED','CANCELLED')
                       THEN d.last_ended_at ELSE NULL END
  FROM derived d
 WHERE o.id = d.id;
