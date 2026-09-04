# SnowOps v17 — local concurrency and report-lifecycle hardening

## Scope

This pass was performed on the delivered `snowops_fixed_v16.zip`. It focuses on defects that can be corrected locally without live Telegram, Open-Meteo, Overpass, Redis, S3/MinIO, Docker or a deployed PostGIS instance.

## Confirmed defects corrected

### Coverage recalculation lost updates

The v16 worker claimed a dirty work session, recalculated it and then unconditionally set `coverage_recalc_requested_at` to `NULL`. A GPS batch received while calculation was running could therefore be erased by the older worker.

V17 adds migration `V32__coverage_recalculation_generation.sql` and a monotonic `coverage_recalc_generation`:

- every accepted GPS batch increments the generation;
- the first dirty timestamp is preserved, so continuous tracking cannot postpone recalculation indefinitely;
- a worker claims both the session and its current generation;
- completion clears the dirty timestamp only when the generation is unchanged;
- a GPS batch received during calculation leaves the session dirty for the next pass;
- expired worker leases remain reclaimable after a process crash.

### Incorrect GPS gap count

`CoverageService.gpsGapCount()` contained a duplicated nested loop in the previous code lineage. One actual gap could be counted repeatedly. V17 counts every adjacent timestamp interval exactly once and adds a regression test.

### Inconsistent automatic and final coverage

After a manual decision, compatibility fields and summaries could still expose the automatic percentage next to the final manual status. V17:

- preserves automatic percentage in `automatic_coverage_percent`;
- exposes an effective final percentage in the compatibility result;
- maps manual `COVERED` to 100%;
- maps manual `NOT_COVERED`, `UNREACHABLE` and `IGNORED` to 0%;
- retains the automatic percentage for partial/disputed decisions;
- uses the same rule in reports and the UI metric.

### Mutable road data in report summaries

The signed snapshot already used `work_session_road_scope`, but persisted ADMIN/PUBLIC/CONTRACTOR summary text could still use current road priority, length and automatic coverage. V17 builds draft and published summaries from:

- frozen road membership;
- frozen road length;
- frozen priority;
- frozen winter-active flag;
- final coverage decision.

### Missing report revision workflow in the UI

The backend could create corrections and revoke reports, but the administrative page exposed only the current report. V17 adds:

- `GET /api/work-sessions/{id}/reports`;
- complete report history ordered by revision;
- revision status, publication time, reason and snapshot SHA-256;
- a correction form for settlement managers;
- controlled revocation with a mandatory reason;
- explicit `canManageActions` in `WorkSessionView`, so viewer UI does not infer permissions from secret-link presence.

### Read-only evidence access mismatch

`SETTLEMENT_VIEWER` could list evidence metadata but opening the file required evidence-management permission. V17 separates view and moderation checks:

- viewers may open evidence belonging to settlements they can view;
- moderation remains restricted to management roles;
- tenant lookup still happens by evidence ID before authorization.

### Media storage work was not multi-instance safe

The previous reconciliation loop selected up to 100 mutable JPA rows without claiming them and performed local/S3 operations inside database transactions. Multiple backend instances could process the same object, while slow remote storage held a JDBC transaction open.

V17 adds migration `V33__media_storage_claims.sql` and:

- per-object `claimed_by` / `claimed_until` leases;
- `FOR UPDATE SKIP LOCKED` claiming;
- retry attempts and `next_attempt_at`;
- exponential retry delay capped at one hour;
- one-object claims immediately before work;
- storage I/O outside the database transaction;
- conditional completion/failure by lease owner;
- idempotent tolerance if a lease expires during a slow storage operation;
- configurable batch size and lease duration.

## New regression coverage

- `CoverageServiceLogicTest` verifies exact GPS gap counting and final manual percentage semantics.
- `AccessControlServiceTest` verifies that a settlement viewer can read but cannot moderate evidence.
- `FlywayPostgisIT` contains a coverage-generation scenario proving that a worker cannot clear GPS received during its run.
- `scripts/static_contracts.py` now protects coverage-generation logic, frozen/final report summaries, report history, evidence view authorization and lease-based media reconciliation.

## Configuration additions

- `SNOWOPS_MEDIA_RECONCILIATION_BATCH_SIZE` — default `100`.
- `SNOWOPS_MEDIA_STORAGE_CLAIM_LEASE_SECONDS` — default `120`, with a Java-enforced minimum of 60 seconds.

## Local verification completed

- All Java production and test sources parsed using the JDK compiler parser: 131 files.
- TypeScript/TSX passed a dependency-independent local type/syntax pass using temporary declaration stubs.
- Flyway migration numbering and JPA-column contracts passed: 28 migrations, 29 models.
- YAML and Maven XML parsed successfully.
- `git diff --check` passed.
- ZIP integrity and post-package verification are recorded in the generated v17 manifest.

## Verification not available in this environment

The environment does not contain Maven, Docker, downloaded npm dependencies, a running PostgreSQL/PostGIS server, Redis or MinIO, and external package registries are unavailable. Therefore this pass cannot honestly claim:

- successful `mvn test` / `mvn verify`;
- execution of the new Flyway migrations against a live PostGIS database;
- a real Vite production bundle;
- Testcontainers, Redis or S3/MinIO integration execution;
- Docker Compose startup.

The source-level and artifact-level checks above were completed; runtime verification must still be performed in CI or a development machine with those dependencies.
