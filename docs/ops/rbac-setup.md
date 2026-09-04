# RBAC setup

SnowOps v42 stores users in `user_accounts` and access scopes in `user_memberships`. The executable boundary expectations are defined in [`security-boundary-matrix.md`](security-boundary-matrix.md).

## Roles

- `SYSTEM_ADMIN`: all organizations and settlements.
- `ORG_ADMIN`: all settlements in one organization.
- `SETTLEMENT_ADMIN`: one settlement, full operational rights.
- `SETTLEMENT_VIEWER`: one settlement, read-only.
- `CONTRACTOR`: scoped view access for contractor-side review; driver start/stop still uses driver links.

## Local demo account

The explicit local `demo` profile is seeded by Flyway:

- login: `admin`;
- password: `snowops-demo`;
- role: `SYSTEM_ADMIN`.

Production must never use this credential. On first `prod` start, the mounted `SNOWOPS_ADMIN_PASSWORD_FILE` replaces only the historical unsafe demo administrator; startup then fails if any active `{noop}`/demo password remains.

## Production password bootstrap

```bash
mkdir -p deploy/secrets
printf '%s' 'a-unique-random-password-with-16-plus-characters' > deploy/secrets/admin-password
chmod 600 deploy/secrets/admin-password
```

Do not put plaintext passwords or `{noop}` hashes into SQL/runbooks.

## Example: settlement viewer

Generate a Spring-compatible bcrypt hash outside the database and inject it through a protected variable in the administration procedure:

```sql
-- :viewer_password_hash must be a complete {bcrypt}... value generated securely.
INSERT INTO user_accounts(username, password_hash, display_name, active)
VALUES ('viewer-pilot', :viewer_password_hash, 'Pilot viewer', true);

INSERT INTO user_memberships(user_id, settlement_id, role, active)
SELECT u.id, s.id, 'SETTLEMENT_VIEWER', true
FROM user_accounts u
JOIN settlements s ON s.public_slug = 'lesnoy-bereg'
WHERE u.username = 'viewer-pilot';
```

After provisioning, verify both the allowed settlement and one denied settlement through the HTTP security matrix. Direct database insertion alone is not acceptance evidence.
