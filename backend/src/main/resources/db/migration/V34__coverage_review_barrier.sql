-- A reviewed/published report must never race with delayed GPS coverage work.
-- Application code clears the dirty generation under the work-session row lock before review.
CREATE OR REPLACE FUNCTION snowops_require_current_coverage_for_final_status()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status IN ('REVIEWED', 'PUBLISHED')
       AND OLD.status IS DISTINCT FROM NEW.status
       AND NEW.coverage_recalc_requested_at IS NOT NULL THEN
        RAISE EXCEPTION 'Cannot transition work session % to % while coverage recalculation is pending', NEW.id, NEW.status
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_work_sessions_current_coverage_before_final_status ON work_sessions;
CREATE TRIGGER trg_work_sessions_current_coverage_before_final_status
BEFORE UPDATE OF status ON work_sessions
FOR EACH ROW EXECUTE FUNCTION snowops_require_current_coverage_for_final_status();

-- Claims held by an old worker are meaningless once a row is already final.
UPDATE work_sessions
SET coverage_claimed_by = NULL,
    coverage_claimed_until = NULL
WHERE status IN ('REVIEWED', 'PUBLISHED', 'CANCELLED');
