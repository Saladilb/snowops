# SnowOps v20 — Comprehensive Hardening

## Scope

This release is one broad audit and repair wave over the v19 archive. The review followed the complete operational chain instead of inspecting one isolated service at a time:

`settlement/plan → operation → work session → driver GPS/evidence → coverage → cost → contractor claim/dispute → administrative review → publication → correction/revocation → retention`

The pass covered business invariants, concurrency, tenant/role boundaries, immutable evidence, SQL migrations, query shape, frontend permissions, CI contracts and artifact reproducibility.

## Confirmed defects fixed

### 1. Financial decisions and two-person approval

- Added `FinancialDecisionService` as the single decision engine for normal review and financial-dispute resolution.
- `APPROVED` must equal the calculated amount; every difference is `ADJUSTED` and requires a reason.
- Large adjustments are bound to the exact tuple:
  - calculated amount used as the basis;
  - approved amount;
  - delta;
  - normalized reason.
- Changing the calculated basis, amount or reason invalidates the previous second approval and starts a new approval round.
- The same user cannot provide both approvals.
- Recalculation invalidates stale final/pending decisions instead of silently retaining them.
- Rejected/cancelled disputes clear pending approval state and refresh draft reports.
- Accepted disputes move the session into the frozen `REVIEWED` state, revoke driver access and update the parent operation.
- Contractor claims/disputes are accepted only in the post-completion, pre-review window.
- Publication fails when the financial decision is missing, pending, rejected, stale or based on a different calculation.

### 2. Coverage finalization and review barrier

- Added `CoverageFinalizationService` to synchronize coverage, cost and draft reports against one GPS generation.
- Administrative financial decisions fail closed when new GPS work appears after the session has already been frozen.
- V35 makes coverage immutable from `REVIEWED` onward and freezes the measured/billed basis while still permitting the second approval metadata update.
- Existing clean v19 decisions are migrated from `COMPLETED` to `REVIEWED`; migration aborts if pending coverage work makes that unsafe.

### 3. Frozen evidence and live-map consistency

- Evidence road matching now uses `work_session_road_scope`, not the mutable current road catalog.
- Signed snapshots reject evidence linked outside the frozen scope.
- Public live maps use the session road snapshot when a session exists, including frozen name, geometry, length, priority and winter-active state.
- Report summaries use the frozen scope and final manual/automatic coverage semantics.

### 4. GPS ordering and anti-spoofing consistency

- GPS points in a batch are processed in `recordedAt` order.
- Out-of-order inserts are checked against both the previous and next accepted point.
- Added forward teleport and derived-speed checks so a late point cannot pass merely because it looks plausible relative to the previous point.
- Added regression coverage for the forward-neighbour case.

### 5. Operation lifecycle

- Added `OperationLifecycleService` as the single persisted derivation of operation status.
- Status now considers all child sessions, open incidents and the existence of a current finalized PUBLIC report.
- A revoked/replaced-without-current report no longer leaves the operation incorrectly marked `PUBLISHED`.
- Report correction, revocation, incident resolution, review and dispute resolution resynchronize the parent operation.
- Read operations no longer mutate the operation status as a side effect.

### 6. Performance and scheduled jobs

- Removed operation-list N+1 queries:
  - child sessions load in one query;
  - calculated/approved totals and open incident counts load in one grouped query.
- Removed season-budget N+1 aggregation with one grouped approved-spend query.
- GPS retention uses `FOR UPDATE OF p SKIP LOCKED`.
- Public-report retention is bounded by a configurable batch and uses `FOR UPDATE OF r SKIP LOCKED`.
- Added `SNOWOPS_REPORT_RETENTION_BATCH_SIZE` configuration.

### 7. Creation integrity

- Work-session creation rejects inactive vehicles.
- Creation rejects an empty frozen road scope instead of allowing a session that fails later during coverage/publication.
- Operation creation already validates weather and budget settlement ownership; rate creation validates contractor/settlement organization ownership.

### 8. Role and API hardening

- Centralized frontend permissions in `permissions.ts`.
- `SETTLEMENT_VIEWER` receives a real read-only interface instead of edit controls that always end in HTTP 403.
- Read-only gating covers dashboard, weather, resources, settings, operation/budget/material/incident/dispute actions, road map editing and pilot checklist actions.
- Swagger/OpenAPI endpoints require `SYSTEM_ADMIN`, not merely an authenticated account.
- Generic report correction no longer advertises financial fields that the backend cannot safely apply. It is explicitly narrative-only and preserves the signed financial snapshot.

### 9. Database integrity migration

V35 adds and/or replaces:

- `approval_basis_calculated_kopecks` and approval-basis constraints;
- dispute/session lifecycle guards compatible with two-stage approval;
- coverage immutability from review onward, checking OLD and NEW parents;
- immutable calculated/contractor-claim basis for reviewed sessions;
- fully immutable published financial history;
- migration preflight for dirty final decisions;
- repair of old session and operation states using current PUBLIC-report validity and open incidents.

### 10. Tests and permanent contracts

Added or expanded:

- `FinancialDecisionServiceTest`;
- `OperationLifecycleServiceTest`;
- `OperationsServiceListBatchTest`;
- `WorkSessionCreationIntegrityTest`;
- dispute, review, snapshot, public-view, budget/rate and telemetry regression tests;
- executable Node permission tests using the built-in Node test runner;
- CI execution of frontend permission tests;
- static contracts for financial basis, frozen scope, bidirectional GPS checks, batch queries, role gating, V35 integrity and protected API documentation.

## Local verification performed

The following checks were actually executed in the artifact-building environment:

- `python3 scripts/static_contracts.py` — passed;
- frontend permission tests — 4/4 passed;
- TypeScript/TSX parser check for application and permission-test sources — passed;
- Java structural lexer scan — passed;
- YAML parsing for CI, compose and application configuration — passed;
- Maven POM XML parsing — passed;
- `git diff --check` — passed;
- ZIP integrity and post-package revalidation are recorded in the v20 manifest.

## Verification not available in this environment

The environment does not contain Maven, Docker, PostgreSQL/PostGIS, Redis, MinIO or installed frontend dependencies, and external dependency registries are unavailable. Therefore this release does **not** claim that the following were executed locally:

- `mvn clean verify` / JUnit / Testcontainers;
- applying V35 to a real V19 PostgreSQL/PostGIS database;
- `npm install`/`npm ci`, full TypeScript semantic typecheck or Vite build;
- Docker image or Compose startup;
- live Redis, S3/MinIO, Telegram, weather or OSM integration tests.

CI is configured to perform Maven verification, frontend installation/typecheck/build, permission tests and Docker image builds when normal networked runners are available.

## Explicitly remaining — not disguised as completed

1. **Published financial correction workflow.** Ordinary report correction is now honestly narrative-only. Correcting an already published amount still requires a dedicated proposal + two-person approval + new signed report revision + season aggregate semantics. It was not added speculatively without runtime verification.
2. **Browser GPS trust ceiling.** Server-side heuristics improve consistency but cannot prove physical tractor presence. Strong proof still requires a signed native application or managed hardware device.
3. **Frontend reproducibility.** Direct dependencies are pinned, but no `package-lock.json` can be generated offline. CI still uses `npm install` until a lock file is generated in a networked environment.
4. **Large-file architecture.** Several backend services and React pages remain too large. They should be split only after establishing a real green runtime baseline, not while compilation and integration execution are unavailable.
5. **Full runtime evidence.** v20 is statically hardened and packaged, but it is not labelled production-verified until the real build/migration/integration gates run.
