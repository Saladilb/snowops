CREATE OR REPLACE FUNCTION snowops_require_active_system_admin()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    -- Constraint triggers run at commit; serialize the check so concurrent direct SQL
    -- transactions cannot both observe the other administrator as still active.
    PERFORM pg_advisory_xact_lock(8432751902146);
    IF NOT EXISTS (
        SELECT 1
        FROM user_memberships membership
        JOIN user_accounts account ON account.id = membership.user_id
        WHERE membership.role = 'SYSTEM_ADMIN'
          AND membership.active = true
          AND account.active = true
    ) THEN
        RAISE EXCEPTION USING
            ERRCODE = '23514',
            MESSAGE = 'SnowOps must retain at least one active SYSTEM_ADMIN';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER trg_user_accounts_active_system_admin_guard
AFTER INSERT OR UPDATE OR DELETE ON user_accounts
DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW
EXECUTE FUNCTION snowops_require_active_system_admin();

CREATE CONSTRAINT TRIGGER trg_user_memberships_active_system_admin_guard
AFTER INSERT OR UPDATE OR DELETE ON user_memberships
DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW
EXECUTE FUNCTION snowops_require_active_system_admin();
