# SnowOps v12 — local security, retention and lifecycle hardening

This revision is built directly on `snowops_fixed_v11.zip`. It focuses on defects that could still break a real pilot even when the core GPS/coverage/finance functionality works.

## Fixed critical defects

### Demo route is no longer part of the ordinary driver API

The simulated full-route endpoint was previously registered by the normal `DriverController`, and the base/local configuration enabled the feature by default. It is now isolated in `DemoDriverController` under the profile expression `demo & !prod`.

The backend, frontend and both Compose files default the simulator to disabled. Enabling a cabinet demonstration requires three explicit settings: the Spring `demo` profile, the backend feature flag and the frontend build flag. Production hard-disables the frontend control and cannot instantiate the demo controller while `prod` is active.

### Driver-cookie mutations have an anti-CSRF request guard

All non-safe `/api/driver/**` requests must include `X-SnowOps-Driver-Request: 1`. The browser API client adds the header for JSON and multipart requests. Because the header is non-simple, a cross-origin browser request must pass CORS preflight instead of silently submitting the HttpOnly cookie.

The filter uses servlet paths so it remains active when the application is deployed under a context path. Rejections are returned as `application/problem+json` with `no-store` caching.

The driver cookie is now scoped to `/api/driver` instead of the entire site.

### Driver session mapping no longer leaks a detached entity

The driver session endpoint previously returned a `WorkSession` entity from `DriverWebSessionService.resolve()` after its transaction had ended, then accessed lazy settlement/plan/vehicle associations in another service. This could produce `LazyInitializationException` while opening or refreshing the driver page.

The cookie service now returns only the work-session UUID. `WorkSessionQueryService.driverView(UUID)` reloads and maps the complete driver view inside a read-only transaction. Heartbeat mapping follows the same boundary. The one-time exchange also uses the known work-session UUID instead of resolving the newly issued cookie again.

### Link rotation revokes active cookie sessions

Rotating or revoking a bootstrap link now also revokes every active `driver_web_sessions` row for that work session. A driver who already exchanged the old link can no longer continue using its cookie after an administrator invalidates the link.

Old expired/revoked web-session rows are removed in a bounded batch of 1,000 every 15 minutes after the configured retention period. Cleanup uses `FOR UPDATE SKIP LOCKED` and dedicated expiry/revocation indexes.

### Legacy path-token flow is removed end to end

Dead service methods accepting raw driver-link tokens were removed from tracking, evidence, session lifecycle, query and link services. The React route `/driver/:token` is gone.

Both nginx layers now intercept pre-v11 `/driver/<token>` URLs with access logging disabled and redirect to the clean `/driver` page. The deployment proxy no longer forwards such paths to the backend. Existing old links must be reissued.

### Public evidence obeys report retention immediately

A direct `/public/evidence/{id}/content` URL now requires a currently published PUBLIC report whose publication time is still inside the settlement report-retention window. Replaced, revoked, archived and expired public reports no longer leave their media downloadable through a known UUID.

Evidence responses use `Cache-Control: no-store`, so revocation or retention changes are not hidden behind a five-minute public browser/proxy cache.

The main public settlement query applies the same report-retention cutoff immediately rather than waiting for the scheduled archival job.

### Retryable media staging files cannot be deleted as orphans

The reconciliation job previously deleted old local staging files without checking whether a `media_storage_objects` row still referenced them. A delayed or failing S3/MinIO finalization could therefore lose the only retryable copy.

The cleanup now obtains all database-referenced STAGING keys and excludes them from orphan deletion. Only old files with no active database owner are removed.

### Season budgets cannot overlap

Budget creation now rejects a period overlapping any existing budget for the same settlement. `V28__security_retention_and_budget_integrity.sql` adds a PostgreSQL trigger protected by a settlement-scoped advisory transaction lock, so two concurrent inserts cannot both pass an application pre-check.

### Credential prefixes are no longer used as local bucket identifiers

Controllers no longer take literal substrings of driver bootstrap tokens or cookies when constructing rate-limit bucket input. A short SHA-256 fingerprint is used instead. `RateLimitService` still hashes the complete composed key before Redis/local storage, providing an additional independent boundary.

## Configuration and operations

- Added `application-demo.yml`.
- Added driver-session cleanup timing and retention settings to normal and production configuration examples.
- Local Compose no longer enables the simulated route implicitly.
- Frontend Docker builds accept `VITE_ENABLE_TEST_ROUTE`, defaulting to false.
- Production Compose hard-disables that frontend switch.
- Production runbook documents invalidation/reissue of legacy driver links and the explicit demo constraints.

## Database migration

`V28__security_retention_and_budget_integrity.sql` adds:

- cleanup indexes for `driver_web_sessions.expires_at` and `revoked_at`;
- race-safe season-budget overlap prevention.

## Tests added or expanded

- driver request guard rejection, acceptance and context-path behavior;
- bootstrap exchange stores only a hashed cookie credential and revokes the one-time link;
- web-session resolution returns only the work-session UUID and updates last-seen state;
- bounded old-session cleanup;
- direct public evidence access after report retention expiry;
- database-referenced staging files survive orphan cleanup;
- service-level overlapping season-budget rejection;
- PostgreSQL-level overlapping season-budget rejection;
- deterministic secret fingerprints without raw prefix leakage.

## Static repository contracts

`scripts/static_contracts.py` now additionally checks:

- explicit JPA join columns as well as ordinary columns against Flyway migrations;
- absence of path-token React routes, backend mappings and dead service APIs;
- URL-fragment bootstrap cleanup;
- driver anti-CSRF header/filter presence;
- `/api/driver` cookie scope;
- no detached `WorkSession` return from the cookie-session service;
- explicit transactional UUID driver-view mapping;
- demo controller/profile isolation and disabled defaults;
- no backend proxying or access logging of legacy path-token links;
- protected media staging cleanup;
- cookie-session revocation during link invalidation;
- no raw credential substring bucket identifiers;
- production frontend demo controls disabled.

## Local verification performed

- `git diff --check`;
- repository static contracts;
- YAML parsing for Spring, Compose and GitHub Actions files;
- Maven POM XML parsing;
- TypeScript/TSX syntax transpilation using the installed TypeScript compiler;
- TypeScript project checking with temporary ambient declarations for unavailable third-party packages;
- Java lexical delimiter validation for production and test sources;
- a `javac` parser pass confirming no Java syntax diagnostics before dependency-resolution errors;
- JPA column/join-column to migration consistency.

During this pass, an offline `npm install --package-lock-only` was attempted and failed because `@types/leaflet` and the remaining dependency graph were not present in the local npm cache.

## Verification limitations

The environment still has no Maven, Docker, PostgreSQL/PostGIS or installed frontend dependencies, and DNS access to Maven/npm repositories is unavailable. Therefore this revision cannot honestly claim a full Maven test run, real Vite bundle, Testcontainers migration execution, Docker image build, Redis multi-instance run, MinIO/S3 integration run or live external-provider test.

The source-level and static checks above passed, but the final deployment should still run the committed CI workflow in an environment with dependency and Docker access. A complete `package-lock.json` also remains blocked until npm can resolve the full transitive graph.
