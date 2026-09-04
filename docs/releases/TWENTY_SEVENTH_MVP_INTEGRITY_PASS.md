# SnowOps v27 — dependency, map and session-integrity pass

## Goal

This pass closes the remaining correctness and commercial-compliance gaps found in the v26 review without adding a new business module or requiring an intermediate field route.

## Delivered

### Explicit REAL/TEST sessions

- Added `WorkSessionMode { REAL, TEST }` to the API, entity, public/driver/contractor views, reports and frontend.
- Added Flyway V42 to migrate legacy reason prefixes into `session_mode` and enforce a database check constraint.
- Added a database trigger that permits changing mode only while the session remains `PLANNED`, including protection against changing the mode in the same statement that starts the session.
- Simulation access, public labels and the pilot scorecard now use the explicit mode; the free-text reason no longer controls business behavior.
- Legacy reason parsing remains only for old immutable report snapshots and one-time migration compatibility.

### Map-provider compliance and dependency simplification

- Removed React-Leaflet and `@react-leaflet/core` from the dependency graph.
- Reimplemented the map with direct Leaflet while preserving roads, GPS tracks, evidence, draft geometry, tooltips and click handlers.
- Kept a stable Leaflet instance and replaceable data layer so GPS refreshes do not recreate the map.
- Added build-time `VITE_TILE_URL`, `VITE_TILE_ATTRIBUTION` and `SNOWOPS_TILE_CSP_SOURCE` configuration.
- Defaulted to the exact public OSM tile URL without rotating subdomains, preserved visible linked attribution and changed the map-serving referrer policy to `strict-origin-when-cross-origin`.
- Added provider/CSP guidance and third-party notices.

### Reproducible frontend dependency graph

- Rebuilt `package-lock.json` without React-Leaflet.
- Every non-root package entry has an exact version, trusted npm registry URL and SHA-512 integrity value.
- Added `npm run verify:lockfile`; CI runs it before `npm ci` and rejects lockfile rewrites.
- Added regression contracts for direct Leaflet, the exact tile URL, attribution, CSP/referrer policy and explicit session mode.

## Verification in the artifact-building environment

Passed:

- fail-closed lockfile verification;
- dependency-free frontend tests;
- static repository contracts;
- JSON/YAML and shell parsing;
- Java record-constructor consistency and source-level syntax checks;
- archive integrity, clean extraction and per-file SHA-256 comparison.

Not executed locally:

- Maven unit and Testcontainers/PostGIS suite, because Maven distribution/dependencies could not be resolved from the isolated environment;
- clean `npm ci`, TypeScript typecheck and Vite build, because DNS access to the npm registry failed with `EAI_AGAIN`;
- Docker/Compose, Chromium acceptance and image scanning, because Docker is not installed.

All remain mandatory fail-closed CI steps. No real user or field route was requested or performed.
