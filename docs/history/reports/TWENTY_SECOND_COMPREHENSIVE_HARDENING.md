# SnowOps v22 — production configuration and financial-period integrity hardening

Date: 2026-08-02
Baseline: `snowops_fixed_v21 (2).zip`

## Scope

This pass reviewed the next connected high-risk package rather than applying isolated edits:

- production Compose and `.env.prod` behavior;
- backend/frontend/nginx upload boundaries;
- healthchecks and deploy-time feature switches;
- GPS/coverage and worker tuning visibility in production;
- contractor tariff and seasonal-budget concurrency;
- financial duration/SLA bounds across HTTP, services and PostgreSQL;
- incident geolocation integrity;
- stable API conflict semantics;
- permanent static/frontend regression contracts.

## Confirmed defects fixed

### 1. Most production tuning variables were silently ignored

The backend exposed many `SNOWOPS_*` settings, but `docker-compose.prod.yml` passed only a subset into the container. Values placed in `.env.prod` for GPS quality, coverage workers, media reconciliation, retention, outbox retry behavior, weather/OSM timeouts and several security limits therefore had no effect.

Fix:

- every backend `SNOWOPS_*` placeholder is now represented in production Compose;
- every tunable setting is documented in `.env.prod.example`;
- intentionally fixed production policies are hard-coded and deliberately omitted from `.env.prod.example`;
- static and frontend runtime tests derive the variable set from `application.yml`/`application-prod.yml`, so future settings cannot be added without a deployment contract.

### 2. The documented frontend origin was not the value used by Compose

`.env.prod.example` exposed `SNOWOPS_FRONTEND_ORIGIN`, while Compose reconstructed the origin from `SNOWOPS_DOMAIN`. An operator could update the documented value and observe no change.

Fix:

- Compose now requires and passes the documented `SNOWOPS_FRONTEND_ORIGIN` value directly;
- deployment documentation explains the distinction between TLS virtual-host domain and externally reachable frontend origin.

### 3. Media feature flags could diverge between backend and frontend

Production and local Compose used a separate `VITE_ENABLE_MEDIA_CAPTURE` source for the frontend. A deployment could enable the backend but build a frontend without controls, or expose controls while the backend rejected uploads.

Fix:

- both Compose files build the frontend from `SNOWOPS_FEATURE_MEDIA_CAPTURE_ENABLED`, the same switch consumed by the backend;
- production demo route controls remain hard-disabled.

### 4. Production healthcheck invoked a missing executable

The backend runtime image installs `curl`, but production Compose used `wget`. The application could be healthy while Compose continuously reported the container unhealthy.

Fix:

- readiness healthcheck now uses `curl -fsS` against `/actuator/health/readiness`;
- runtime contracts pin this executable/endpoint pairing.

### 5. The backend upload ceiling was below the proxy contract

Nginx accepted a 26 MB request and media validation allowed a 25 MB file, but the production Spring profile defaulted to 12/13 MB. Valid evidence could be rejected before domain validation.

Fix:

- Spring production defaults are 25 MB per file and 26 MB per request;
- the values are explicit production environment variables;
- nginx has 120-second upstream read/send timeouts for evidence traffic.

### 6. Contractor-rate overlap protection was check-then-insert only

Two concurrent requests could both pass `hasOverlappingRate` and commit overlapping active tariffs at the same applicability level. That makes cost snapshots nondeterministic.

Fix in V37:

- `btree_gist`-backed exclusion constraint serializes the actual invariant for contractor, settlement/global scope and half-open validity period;
- existing overlap is checked fail-closed before the constraint is installed;
- the service flushes immediately so a conflict is returned inside the initiating request;
- the API maps the constraint to `CONTRACTOR_RATE_PERIOD_OVERLAP`.

### 7. Seasonal-budget overlap relied on a custom trigger

The previous advisory-lock trigger was race-safe but duplicated business logic and left the invariant outside a declarative schema constraint.

Fix in V37:

- overlapping date ranges are enforced by a GiST exclusion constraint;
- the superseded trigger/function are removed;
- existing overlaps abort migration;
- concurrent conflicts retain `SEASON_BUDGET_PERIOD_OVERLAP`.

### 8. Duration and SLA values had incomplete upper bounds

Several fields accepted arbitrarily large integers at one or more layers. That allowed nonsensical week/month-scale rounding or SLA values to enter through non-HTTP callers or legacy data.

Fix:

- maximum minimum billable time: 10,080 minutes (one week);
- maximum rounding interval: 1,440 minutes (one day);
- maximum operation response SLA: 10,080 minutes;
- API annotations, defensive service checks and V37 constraints are aligned;
- V37 fails closed when legacy rows violate the new contract.

### 9. Partial incident coordinates were silently dropped

A request containing only latitude or only longitude created an incident without a location. The caller received success despite losing supplied evidence.

Fix:

- latitude and longitude must be both absent or both present;
- partial input returns `INCIDENT_COORDINATES_INCOMPLETE` before persistence or notifications.

### 10. Expected concurrency conflicts became generic database errors

Even after database protection, exclusion conflicts were exposed as generic `DATA_CONFLICT`, forcing the UI/operator to guess what happened.

Fix:

- known tariff and budget exclusion constraints map to stable domain codes and actionable messages;
- expected concurrency conflicts log without a full warning stack trace;
- unknown integrity failures remain generic and fail closed.

### 11. Invalid GPS and coverage-worker tuning could start with unsafe behavior

Several newly exposed production values were accepted without relational validation. Examples included a hard-reject accuracy below the accepted threshold, teleport speed below normal vehicle speed, a LOST timeout below DELAYED, or a zero coverage worker batch. Some workers silently clamped values, masking the deployment error.

Fix:

- telemetry accuracy, speed and road-matching thresholds are finite, positive and correctly ordered;
- GPS health requires `0 < delayed < lost`;
- coverage recalculation requires a batch of 1–1000, non-negative debounce and a lease of at least 30 seconds;
- invalid combinations fail startup with an explicit configuration error.

## Tests and permanent contracts added

- `ApiExceptionHandlerIntegrityTest`
  - tariff overlap mapping;
  - seasonal-budget overlap mapping;
  - generic fallback for unknown constraints.
- `OperationsServiceInputBoundsTest`
  - defensive response-SLA upper bound.
- `OperationsServiceIncidentIntegrityTest`
  - partial coordinate rejection before persistence.
- `OperationsServiceRateTest`
  - negative duration rejection;
  - immediate flush for race-conflict visibility.
- `WorkSessionCreationIntegrityTest`
  - defensive minimum-billable-time upper bound.
- `TelemetryQualityServiceTest`, `GpsHealthMonitorServiceConfigurationTest`, `CoverageRecalculationServiceTest`
  - fail-fast rejection of unsafe GPS/worker threshold combinations.
- `frontend/tests/runtime-assets.test.mjs`
  - automatically verifies every configured production variable has a Compose key;
  - tunable variables must be passed through and documented;
  - fixed security policies must not masquerade as `.env` switches;
  - upload, healthcheck and media-feature alignment.
- `scripts/static_contracts.py`
  - same full configuration-surface contract;
  - V37 bounds/exclusion/trigger-removal requirements;
  - stable financial conflict-code requirements.

## Verification performed locally

- static repository contracts: PASS;
- frontend runtime asset tests: 6/6 PASS;
- frontend permission tests: 4/4 PASS;
- YAML/XML/JSON parsing: PASS;
- TypeScript/TSX syntactic parser pass: PASS;
- Java `javac` syntax diagnostic scan: PASS (dependency-resolution diagnostics excluded);
- explicit Spring constructor graph: no cycles;
- whitespace/diff checks: PASS;
- ZIP integrity, clean extraction, post-package contract rerun and file-by-file hash comparison are performed during artifact assembly.

## Not verified in this environment

- `mvn clean verify`, JUnit and Testcontainers execution (Maven/dependencies unavailable);
- live Flyway V1→V37 and V21→V37 upgrade against PostgreSQL/PostGIS;
- real concurrent insert tests against the GiST exclusion constraints;
- Redis, MinIO/S3 and multi-instance integration;
- full npm dependency install, `tsc -b` against project dependencies and Vite production build;
- Docker/Compose startup;
- real-device/user validation is deliberately deferred until the final assembled MVP; it is not an intermediate release gate.

## Remaining deliberate limitations/debt

- Browser GPS is still weak physical-presence evidence; native/hardware-signed telemetry is required for stronger assurance.
- Coverage remains heuristic map matching rather than a full road-graph/HMM matcher.
- Adding `btree_gist` requires permission to install the standard PostgreSQL extension during migration; this must be checked on the target managed database.
- The project still lacks a committed frontend lockfile because the configured dependency registry was unavailable in this environment.
- Large backend services and React pages should be split only after full runtime regression execution is available.

## Honest status

v22 is a connected source/schema/deployment hardening of v21. It materially closes silent production misconfiguration and financial-period races. Database/container execution remained unverified in that build environment; real user/field validation is intentionally deferred until the final assembled MVP.
