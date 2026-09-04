# SnowOps v11 — local hardening

This revision is built directly on `snowops_fixed_v10.zip`. It focuses on correctness, immutable evidence, concurrency, telemetry trust and completing the multi-vehicle workflow rather than decorative UI changes.

## Fixed critical defects

### Publication now uses the frozen road scope

Published snapshots are built from `work_session_road_scope`, not from the mutable road catalogue. The frozen document now carries road name, geometry, length, priority, winter flag, cleaning-plan order, requirement, target and notes.

The session also freezes mutable display metadata at creation time:

- cleaning-plan name and description;
- contractor name;
- vehicle name and plate number.

Changing a road, plan, contractor or vehicle after the trip can no longer rewrite the later published history.

### Financial dispute resolution changes the real financial result

Resolving a dispute now updates `CostCalculation` atomically and uses the same `APPROVED`/`ADJUSTED` rules as manual review. Large deviations enter `PENDING_SECOND_APPROVAL`; the second approver must be a different user and must confirm the same amount. Rejection requires a reason and does not erase an earlier completed approval trail.

### Driver bootstrap no longer uses a backend path token

New driver links are generated as `/driver#token=...`. URL fragments are not sent to nginx or the backend. The browser removes the token from the address before exchange and continues through an HttpOnly cookie. The exchange endpoint accepts the token in a validated POST body.

The exchange now revalidates the token while holding a pessimistic lock on the work session, preventing two concurrent requests from consuming the same one-time link. The React bootstrap was also separated from normal cookie refreshes, preventing repeated exchange of an already revoked token under refresh or StrictMode.

### GPS batches are idempotent and signed devices have replay protection

Telemetry now records an explicit trust level:

- `BROWSER_WEAK`;
- `APP_SIGNED`;
- `HARDWARE_SIGNED`;
- `TRUSTED_SOURCE_UNSIGNED`.

A client batch is claimed before point processing. Repeating the same `clientBatchId` returns its stored receipt rather than inserting points again. Signed devices use a per-session/device monotonic sequence; repeated or decreasing sequence numbers are rejected as replay attempts. Invalid points do not consume the sequence number.

Coverage stores trusted and weak point counts and reduces evidence confidence when only browser telemetry is available.

### Background workers use short claims

Coverage recalculation and notification delivery now claim work with leases and `FOR UPDATE SKIP LOCKED`. External Telegram/webhook HTTP calls happen outside the database transaction. Delivery finalization is conditional on the active claim, with retry backoff and idempotency keys.

This removes long-lived database locks during network calls and reduces duplicate work when several backend instances are running.

### Contractor tariff periods are protected

Rate creation validates billing-mode amounts and operational limits. Overlapping active rates with equal contractor/settlement specificity are rejected both in service logic and by a PostgreSQL trigger protected with an advisory transaction lock.

## Product completion added locally

- multi-vehicle operations list and detail pages;
- operation creation and linking a new trip to an active operation;
- operation SLA and aggregate financial metrics;
- season-budget creation and display;
- materials and snow-removal accounting;
- incident creation and resolution;
- financial-dispute review and second approval from the operation page;
- settlement-scoped authorization for operations, incidents and disputes;
- automatic/final/manual coverage values separated in API and admin UI.

## Database migration

`V27__local_hardening.sql` adds:

- frozen plan metadata on road scope;
- frozen plan/contractor/vehicle metadata on work sessions;
- telemetry trust and device sequence state;
- trusted/weak coverage counters;
- notification idempotency and lease fields;
- coverage-worker lease fields;
- contractor-rate overlap protection.

The migration backfills the new snapshot fields for existing rows using the best currently available source data.

## Tests and static gates

Added tests cover:

- immutable report capture after live road/metadata mutation;
- one-time driver-link validation under a locked session;
- normal and two-person financial dispute resolution;
- preservation of prior approval audit on dispute rejection;
- tariff amount validation;
- signed telemetry replay handling;
- PostgreSQL tariff-overlap and notification-idempotency constraints.

`scripts/static_contracts.py` is included in CI and checks:

- unique Flyway migration versions;
- explicit JPA columns represented in migrations;
- absence of `MultipartFile.getBytes()`;
- absence of driver-token backend path mappings and newly generated path links;
- required fragment-link cleanup;
- absence of raw `@RequestBody Map` DTOs.

CI now runs the static-contract job first and uses a single Maven `verify` pass instead of duplicating `test` and `verify`.

## Local verification performed

The following checks were completed in the available environment:

- `git diff --check`;
- Python static contracts;
- YAML parsing for CI and Spring configuration;
- TypeScript/TSX syntax transpilation for all frontend sources;
- TypeScript type checking with local ambient declarations for unavailable npm packages;
- Java parser-level validation for production and test sources;
- JPA/migration column consistency;
- ZIP integrity and re-extracted static-contract verification during packaging.

## Verification limitations

The environment does not contain Maven, Docker, PostgreSQL/PostGIS or installed frontend dependencies, and external Maven/npm repositories are unavailable. Therefore this revision cannot honestly claim a completed Maven test run, Vite production build, Testcontainers/PostGIS execution, MinIO integration run or Docker Compose smoke test here.

The frontend lockfile also cannot be generated without resolving the complete npm dependency graph. Exact direct dependency versions remain pinned in `package.json`; generating and committing `package-lock.json`, then changing CI to `npm ci`, remains an environment-dependent follow-up.
