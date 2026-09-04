# SnowOps v21 — comprehensive runtime, media-integrity and PWA hardening

Date: 2026-07-27
Baseline: `snowops_fixed_v20.zip`

## Scope

This was a single cross-layer pass rather than a one-defect iteration. The review covered:

- media staging/finalization/delivery for LOCAL and S3-compatible storage;
- signed public evidence and report-correction lifecycle;
- historical foreign keys and Flyway upgrade safety;
- money/input overflow boundaries;
- printable-report CSP and response caching;
- service-worker/PWA update behavior;
- authentication-startup UX;
- local and production nginx consistency;
- frontend runtime contracts, CI and operational documentation.

## Confirmed defects fixed

### 1. Signed metadata did not prove the stored payload

The report snapshot signed evidence metadata, but the content endpoint returned the current storage object without recalculating its SHA-256. A file changed directly on disk or in S3 could therefore retain valid database/report metadata.

Fix:

- `MediaStorageService.verifyIntegrity` streams the actual object, verifies exact size and SHA-256, and uses constant-time digest comparison;
- both admin and public evidence delivery fail closed on mismatch;
- integrity failures are emitted as high-severity operational logs without exposing credentials or hashes;
- S3 error responses close their streaming body before failure propagation.

### 2. Finalization trusted an already occupied target key

LOCAL/S3 finalization previously treated an existing target as success and discarded staging without proving that the target contained the uploaded bytes.

Fix:

- existing targets are verified before staging is discarded;
- if the target is corrupt and staging still exists, it is replaced and verified;
- new writes are verified after the move/PUT and before the storage row becomes `READY`;
- reconciliation claims now carry immutable expected size/hash;
- the default media claim lease is raised to 300 seconds, with a hard minimum of 180 seconds.

### 3. Storage ownership and integrity metadata were underconstrained

`media_storage_objects.expected_*` remained nullable and one storage object could theoretically be referenced by multiple evidence rows.

Fix in V36:

- migration aborts on duplicate evidence ownership;
- partial unique index `uk_evidence_storage_object` enforces one evidence owner per storage object;
- expected size/hash are backfilled and cross-checked against evidence;
- migration aborts on missing, malformed or conflicting metadata;
- expected size/hash become `NOT NULL` with database checks.

### 4. Late moderation could claim public visibility without a signed revision

After a report was already published, an evidence row omitted from its signed manifest could be marked approved/public. Delivery correctly failed, but the administration state falsely implied that the file was public.

Fix:

- evidence omitted from an active signed PUBLIC report cannot become public directly;
- API returns `EVIDENCE_REPORT_CORRECTION_REQUIRED`;
- the operator must create an audited corrected report revision;
- evidence moderation and visibility transitions now record the real actor and before/after state in the audit log.

### 5. Historical rows still depended on parent cascades

Work sessions, GPS points, pauses and evidence retained old `ON DELETE CASCADE` relationships in the database even though the product treats them as operational history.

Fix in V36:

- settlement → work session;
- work session → GPS;
- work session → pause;
- work session → evidence

are changed to `ON DELETE RESTRICT`.

### 6. Oversized money/material input could become an internal error

`Math.multiplyExact` and `BigDecimal.longValueExact` could escape as arithmetic exceptions. Very large material quantities/prices could therefore produce 500 responses or overflow downstream assumptions.

Fix:

- ruble conversion rejects negative and non-representable values as domain 400 errors;
- quantity, unit price and explicit total have API limits;
- calculated material total is bounded before persistence;
- equivalent PostgreSQL constraints are added by V36.

### 7. Printable report violated the configured CSP

The printable HTML used inline JavaScript while application/nginx CSP allowed only `script-src 'self'`. The print button could therefore be nonfunctional.

Fix:

- inline handler removed;
- `/print-report.js` contains the event handler;
- printable HTML responses are `no-store`, `no-cache`, `nosniff` and `no-referrer`;
- nginx forces revalidation for the non-fingerprinted print script.

### 8. PWA could retain an old application shell

The service worker still used the v10 cache generation, did not explicitly exclude every private/dynamic route, and browser registration could use a cached service-worker script.

Fix:

- cache generation advanced to v21;
- `/api`, `/public`, actuator, Swagger and API docs are never intercepted;
- navigation is network-first with only static shell fallback;
- service-worker registration uses `updateViaCache: 'none'`;
- `sw.js` and `index.html` are no-store/revalidated by nginx;
- old caches are removed on activation.

### 9. PWA manifest was not fully installable

The manifest declared standalone mode but had no application icons.

Fix:

- generated local 192×192 and 512×512 PNG icons;
- added both `any` and `maskable` variants;
- added an Apple touch icon;
- icons are included in the offline shell.

### 10. Temporary authentication backend failure looked like logout

Any `/api/auth/me` failure redirected the user to login, including temporary 5xx/network errors.

Fix:

- only a real 401 redirects to login;
- temporary failures show an explicit retry state;
- the same rule is used for protected routes and initial home routing.

### 11. Local and production nginx behavior diverged

The production edge limited request bodies to 13 MB while the application supported 25 MB and the frontend nginx 26 MB. Locations with their own `add_header` also lost inherited security headers under normal nginx inheritance rules.

Fix:

- production body limit aligned to 26 MB;
- custom-cache and legacy-token locations explicitly retain CSP, nosniff, frame, referrer and permissions headers;
- legacy path-token redirects remain unlogged;
- runtime contract tests cover both nginx configurations.

## Tests and permanent contracts added

- `MediaStorageServiceTest`
  - stored payload verification;
  - tamper rejection;
  - repair of corrupt existing LOCAL target.
- `MediaStorageFinalizerTest`
  - expected integrity metadata reaches finalization;
  - one failed object does not block the next item.
- `EvidenceModerationAuditTest`
  - actor/visibility audit;
  - corrected signed revision required for late public approval.
- `MoneySupportTest`
  - ruble overflow;
  - bounded material calculation.
- `frontend/tests/runtime-assets.test.mjs`
  - private service-worker exclusions;
  - cache generation/revalidation;
  - installable icons;
  - CSP-compatible print action;
  - nginx upload/security consistency;
  - no false logout on transient failure.
- `scripts/static_contracts.py`
  - V36 integrity ownership/metadata/history rules;
  - actual evidence payload verification;
  - finalizer integrity metadata;
  - moderation audit/correction barrier;
  - PWA, nginx and money-overflow contracts.

## Verification performed locally

The following checks were executed successfully on the resulting source tree:

- static repository contracts: 31 Flyway migrations, 29 JPA models;
- frontend runtime asset tests: 6/6;
- frontend permission tests: 4/4;
- YAML, XML and JSON parse checks;
- TypeScript/TSX parser pass over 31 source/test files;
- `javac` parse scan over 144 Java files with no syntax diagnostics (dependency-resolution errors are expected because Maven dependencies are unavailable);
- explicit Spring constructor graph: 68 beans, 176 internal edges, no cycles;
- `git diff --check`;
- ZIP integrity, clean re-extraction, post-package contract rerun and file-by-file hash comparison are performed during artifact assembly.

## Not verified in this environment

These checks require tools/dependencies not present locally and are **not** claimed as passed:

- `mvn clean verify` and actual JUnit execution;
- Flyway V1→V36 against live PostgreSQL/PostGIS and V20→V36 upgrade data;
- Redis, MinIO/S3 and multi-instance integration tests;
- `npm install`, full `tsc -b` with React/Vite type packages, and Vite production build;
- Docker image/Compose startup;
- browser/device PWA installation and real background GPS field test.

## Remaining deliberate limitations/debt

- Browser GPS remains weak evidence; hardware/native signed telemetry is needed for strong physical-presence claims.
- Map matching remains a bounded heuristic, not a full HMM/road-graph matcher.
- Frontend still lacks a committed dependency lock file because the registry/cache is unavailable in this environment; CI therefore still uses `npm install` rather than reproducible `npm ci`.
- Several backend services and React pages remain large. They should be split only behind a working runtime regression suite; refactoring them blindly in this pass would increase risk.
- Actual payload verification performs a full storage read before delivery. This is intentional fail-closed behavior, but large-scale S3 deployment should measure latency and may later add a separately attested immutable/object-lock layer.
- Background tracking reliability still depends on mobile browser/OS behavior; the PWA cannot guarantee native background execution.

## Honest status

v21 is a broad, connected **source-level and static-contract hardening** of v20, not a production certification. The code package is internally consistent under the checks available here, while runtime/database/container verification remains explicitly outstanding.
