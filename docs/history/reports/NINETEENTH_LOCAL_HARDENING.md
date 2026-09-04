# SnowOps v19 — local storage, retention and financial-input hardening

## Scope

This pass audited the v18 archive as a standalone codebase and changed only defects that could be confirmed locally. The focus was continuity of historical media during storage migrations, multi-instance retention safety, consistency of report drafts after financial-dispute decisions, and the final server-side barrier for GPS/media requests already in flight when a large financial review begins.

## Confirmed defects fixed

### 1. Existing S3 objects became unavailable after switching new uploads to LOCAL

`MediaStorageService` created its S3 client only when the current upload backend was `S3`. A deployment that intentionally switched new uploads back to `LOCAL` could therefore no longer read, finalize or delete older `MediaStorageObject` rows whose frozen backend remained `S3`, even when all S3/MinIO credentials were still configured.

v19:

- keeps the S3 client available whenever the complete S3 configuration is present;
- continues routing new uploads through the configured current backend;
- preserves access to historical objects according to each object's own backend;
- fails fast when `S3` is selected for new uploads but its configuration is incomplete;
- adds regression tests for LOCAL-after-S3 migration and incomplete S3 configuration.

### 2. Evidence retention was not safe across backend instances

The scheduled evidence-retention job selected expired rows without a database claim. Two backend instances could select the same evidence and both queue its storage object for deletion, creating duplicate work and inconsistent audit counts.

v19 replaces the plain selection with a transactional native claim using:

- `FOR UPDATE SKIP LOCKED`;
- a bounded ordered batch;
- entity loading while the selected rows remain locked.

Only one retention transaction can now claim a given expired evidence row at a time.

### 3. Financial-dispute decisions left report drafts stale

Accepted/resolved dispute decisions updated `CostCalculation`, but the ADMIN/PUBLIC/CONTRACTOR draft summaries could continue showing the previous calculated or approved amount until another unrelated operation regenerated them.

v19 regenerates report drafts:

- after the first stage of a large two-person adjustment;
- after the final accepted/resolved decision;
- after rejection or cancellation clears a previously pending amount.

The first stage also revokes both the bootstrap driver link and all active driver cookie sessions.

### 4. A driver request already in flight could outlive credential revocation

Revoking a link or cookie prevents later authentication, but it does not stop a request that resolved its credential immediately before the administrator began a large financial adjustment and then waited for the work-session row lock.

v19 adds `DriverInputPolicyService` and invokes it only after `requireWorkSessionForUpdate(...)` has locked the current work-session state. For a completed session with a pending second financial approval, both GPS ingestion and evidence upload fail with `DRIVER_INPUT_CLOSED_FOR_FINANCIAL_REVIEW`.

This is a server-side state check, not merely a credential check, so a previously authenticated request cannot append buffered telemetry or media after the first approval commits.

## Tests and permanent contracts added

- `DriverInputPolicyServiceTest` covers input before review, after first approval and after completed second approval;
- `OperationsServiceFinancialDisputeTest` verifies driver-access revocation and draft regeneration for accepted, pending and rejected dispute outcomes;
- `MediaStorageServiceTest` covers historical S3 accessibility after switching current uploads to LOCAL and fail-fast S3 configuration;
- existing evidence tests were updated for the explicit input-policy dependency;
- `scripts/static_contracts.py` now requires:
  - the post-lock GPS and evidence financial-review barrier;
  - multi-instance retention claiming with `FOR UPDATE SKIP LOCKED`;
  - storage-backend migration compatibility;
  - driver-access revocation and report-draft refresh in the dispute workflow.

## Local verification completed

- repository static contracts;
- duplicate Flyway version and JPA-column/migration checks;
- YAML parsing for Spring, Compose and GitHub Actions files;
- Maven POM XML parsing;
- Python compilation of repository scripts;
- TypeScript/TSX structural parser check;
- Java lexical structure check for production and tests;
- constructor-usage search for all changed services;
- `git diff --check`;
- ZIP integrity and post-extraction contract recheck during artifact packaging.

## Runtime checks not claimed

This environment does not contain Maven, Docker, PostgreSQL/PostGIS, Redis, MinIO or installed frontend dependencies. The npm cache is empty and the registry is unavailable. Therefore this pass does **not** claim:

- successful Maven compilation or JUnit/Testcontainers execution;
- real Flyway execution against PostgreSQL/PostGIS;
- S3/MinIO integration against a live endpoint;
- Redis multi-instance execution;
- Vite production build;
- Docker/Compose startup.

Those remain mandatory before production deployment.
