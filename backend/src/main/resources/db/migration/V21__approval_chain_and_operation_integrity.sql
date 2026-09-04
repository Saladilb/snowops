ALTER TABLE cost_calculations
    ADD COLUMN IF NOT EXISTS first_approved_by varchar(120),
    ADD COLUMN IF NOT EXISTS first_approved_at timestamptz;

CREATE INDEX IF NOT EXISTS idx_cost_calculations_second_approval
    ON cost_calculations(second_approval_required, second_approved_at)
    WHERE second_approval_required = true;

CREATE OR REPLACE FUNCTION snowops_guard_operation_scope()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.operation_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM work_operations o
        WHERE o.id = NEW.operation_id AND o.settlement_id = NEW.settlement_id
    ) THEN
        RAISE EXCEPTION 'Work session operation must belong to the same settlement';
    END IF;
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_work_session_operation_scope ON work_sessions;
CREATE TRIGGER trg_work_session_operation_scope
BEFORE INSERT OR UPDATE OF operation_id, settlement_id ON work_sessions
FOR EACH ROW EXECUTE FUNCTION snowops_guard_operation_scope();
