# Seventh audit and commercial hardening

This pass addressed the remaining issues from the commercial-style review that could be fixed inside the current codebase without a full rewrite.

## Implemented

### Database-backed users and RBAC-lite

- Added `user_accounts` and `user_memberships`.
- Added roles: `SYSTEM_ADMIN`, `ORG_ADMIN`, `SETTLEMENT_ADMIN`, `SETTLEMENT_VIEWER`, `CONTRACTOR`.
- Replaced in-memory configured admin with database-backed `UserDetailsService`.
- Added scoped access guards to admin controllers.
- Settlement lists are now filtered by authenticated user scope unless the user is `SYSTEM_ADMIN`.
- Direct road, weather, plan, session and evidence endpoints now check the owning settlement before returning or mutating data.

### Production safety

- `prod` profile now refuses active `{noop}` / demo passwords in `user_accounts`.
- Swagger/OpenAPI are disabled by default in `prod`.
- Docker frontend build now uses pinned npm dependencies instead of pnpm without a lockfile.
- Frontend dependency versions are pinned to stable exact versions.

### Retention and privacy

- Added per-settlement retention settings:
  - raw GPS retention days;
  - report retention days;
  - evidence retention hours.
- Added scheduled cleanup for raw GPS points after published/cancelled sessions according to settlement retention windows.
- Evidence cleanup already existed and remains active.

### QA/CI

- Added GitHub Actions workflow for backend, frontend and PostGIS integration checks.
- Added a Testcontainers PostGIS integration test that verifies Flyway, PostGIS and seeded RBAC data together.
- Added ops docs for production runbook and RBAC setup.

### UX/product

- Added a pilot-readiness checklist to the admin dashboard.
- GeoJSON import now rejects oversized imports and invalid coordinates.
- Audit entries for weather events and GeoJSON imports now use the authenticated admin username.

### Legal/ops templates

- Added driver consent template.
- Added settlement winter regulation template.
- Added production runbook.
- Added RBAC setup notes.

## Still intentionally not solved here

These require environment/infrastructure or product decisions beyond patching the archive:

- real HTTPS domain and production reverse proxy;
- real backup storage and restore drill;
- real monitoring/alerting stack;
- external weather API provider key and SLA choice;
- human legal review of personal-data documents;
- real field QA with phones likely to be used by tractor drivers;
- lockfile generation in this environment, because dependency resolution repeatedly timed out.

## Local validation required

Run on a machine with Java/Maven/Docker/Node internet access:

```bash
cd backend && mvn test
cd backend && mvn verify
cd frontend && npm install --no-audit --no-fund && npm run build
docker compose up --build
```

Then run:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File ./scripts/smoke.ps1 -BaseUrl http://localhost:8080
powershell.exe -NoProfile -ExecutionPolicy Bypass -File ./scripts/qa.ps1 -BaseUrl http://localhost:8080
```
