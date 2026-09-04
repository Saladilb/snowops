-- v13: keep contractor claims/disputes inside the completed-before-review window.

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
          FROM financial_disputes
         WHERE status IN ('OPEN', 'PENDING_SECOND_APPROVAL')
         GROUP BY work_session_id
        HAVING count(*) > 1
    ) THEN
        RAISE EXCEPTION 'V29 cannot continue: resolve duplicate active financial disputes before deployment';
    END IF;
END;
$$;

CREATE UNIQUE INDEX IF NOT EXISTS uq_financial_disputes_active_session
    ON financial_disputes(work_session_id)
    WHERE status IN ('OPEN', 'PENDING_SECOND_APPROVAL');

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
        IF session_status <> 'COMPLETED' THEN
            RAISE EXCEPTION 'Financial disputes are allowed only for completed sessions before review';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_financial_dispute_session_status ON financial_disputes;
CREATE TRIGGER trg_financial_dispute_session_status
BEFORE INSERT OR UPDATE OF work_session_id, status ON financial_disputes
FOR EACH ROW EXECUTE FUNCTION snowops_guard_active_financial_dispute();

CREATE OR REPLACE FUNCTION snowops_guard_session_financial_review()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status IN ('REVIEWED', 'PUBLISHED')
       AND NEW.status IS DISTINCT FROM OLD.status
       AND EXISTS (
           SELECT 1 FROM financial_disputes d
           WHERE d.work_session_id = NEW.id
             AND d.status IN ('OPEN', 'PENDING_SECOND_APPROVAL')
       ) THEN
        RAISE EXCEPTION 'Work session cannot be reviewed or published with an active financial dispute';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_work_session_financial_review ON work_sessions;
CREATE TRIGGER trg_work_session_financial_review
BEFORE UPDATE OF status ON work_sessions
FOR EACH ROW EXECUTE FUNCTION snowops_guard_session_financial_review();
