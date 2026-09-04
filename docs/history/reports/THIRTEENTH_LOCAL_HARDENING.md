# SnowOps v13 — finance lifecycle, credential isolation and retention consistency

## Scope

This revision is a local hardening pass over the delivered `snowops_fixed_v12.zip`. It focuses on correctness and access-control defects that could alter financial history, expose a driver bootstrap credential to a read-only user, or leave public season aggregates stale after retention archival.

## Fixed

### Financial lifecycle

- Contractor claims and financial disputes are accepted only while a work session is `COMPLETED`.
- A contractor cannot replace a claim while an active dispute exists.
- Active disputes block administrative review and publication in the service layer.
- PostgreSQL also blocks a `COMPLETED -> REVIEWED/PUBLISHED` transition while a dispute is `OPEN` or `PENDING_SECOND_APPROVAL`.
- PostgreSQL permits at most one active dispute per work session.
- Migration V29 performs an explicit duplicate-active-dispute preflight and aborts with a clear remediation message instead of silently choosing or deleting records.
- Final review reconciles `claim_status` with the administrative decision.
- Final review and publication revoke both the bootstrap driver link and already exchanged driver cookie sessions.

### Driver credential isolation

- A `SETTLEMENT_VIEWER` can view a work session but no longer receives `driverPath`.
- Work-session list responses never include driver bootstrap credentials.
- Printable/report reads never include driver bootstrap credentials.
- Only settlement-managing roles may request a detail response that includes the link.
- Removed the unsafe `ApiMapper.workSession(value, details)` overload whose default behavior included the credential.
- Every mapper call must now make an explicit `includeDriverCredential` decision.
- Added a unit test and static repository contracts for this boundary.

### Retention consistency

- Report retention now returns affected settlements from the archival query.
- Each affected season aggregate is recalculated immediately.
- A `RETENTION_APPLIED` audit event records the number of hidden public reports.
- Archival, aggregate refresh and audit are performed in the same transaction.

### Production hardening

- Production Flyway validation no longer ignores missing migrations.
- Enabled `validate-on-migrate`, disabled clean, and disabled out-of-order migrations.
- Added HSTS at the production edge and suppressed nginx version disclosure.
- Tightened DTO bounds for login, slug and GPS batch/device fields.
- Added V29 integration scenarios for active-dispute uniqueness, review blocking and closed finance windows.
- Updated the production runbook and README with the new lifecycle and credential rules.

## Local verification

Completed in this environment:

- `python3 scripts/static_contracts.py`
- `git diff --check`
- YAML parsing for application and compose/CI files
- XML parsing for `backend/pom.xml`
- Python script byte-compilation
- Java parser-level check with `javac`; only unavailable dependency/symbol diagnostics were emitted, with no syntax diagnostics
- TypeScript parser-level check; only unavailable dependency/type diagnostics were emitted, with no syntax diagnostics
- ZIP integrity check after packaging
- Re-extraction of the final ZIP and re-run of static contracts from the extracted artifact

## Not executable in this environment

The following remain unverified here because Maven, Docker, PostgreSQL/PostGIS, Redis, MinIO and installed frontend dependencies are unavailable and external registries are inaccessible:

- Maven unit/integration test execution
- Flyway migration execution against a real V12 database
- Testcontainers/PostGIS tests
- Vite production build
- Docker image and compose startup
- Redis/MinIO multi-instance integration

The added tests and migration checks are included for execution in a normal development or CI environment.
