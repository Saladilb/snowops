# SnowOps v23 — pilot-candidate hardening

Date: 2026-08-02
Baseline: `snowops_fixed_v22.zip`

## Objective

This pass implements the connected set of problems found by the cross-role review without requesting intermediate field work. It focuses on a reliable pilot runtime: driver offline lifecycle, bounded storage and queries, usable administrative decisions, observability, backup/restore, deployment hardening and executable release gates. No new broad product module was added.

## Implemented package

### 1. Offline pause and completion are durable and financially correct

Previously pause/completion required immediate connectivity. A naive retry would have used the server receive time and could overstate billable duration after a network outage.

Implemented:

- the browser persists a single durable `PAUSE` or `COMPLETE` command before stopping local tracking;
- GPS collection, camera capture and Wake Lock stop at the exact local command moment;
- buffered GPS is uploaded before the lifecycle command;
- the command carries `pausedAt`/`completedAt`, retry count and optional completion comment;
- retries are idempotent and continue after reconnect/reload;
- a completion command cannot be downgraded to pause;
- media upload is independent and cannot block completion;
- the server accepts bounded offline time, clamps small future skew, rejects stale/future values, rejects values before initial start and rejects values before the latest resume boundary;
- a tracking generation guard discards geolocation callbacks delivered after local pause/completion.

### 2. Browser queues are bounded and diagnosable

Implemented:

- GPS: 25,000 point cap, 48-hour TTL, global abandoned-session pruning, bounded 200-point cursor batches and O(1)-style count/edge diagnostics rather than full rescans on each callback;
- media: 120 item / 250 MB cap, 48-hour TTL, storage-quota guard and global pruning;
- driver UI shows local/server GPS timestamps, queued GPS/media, media bytes, free browser storage and pending lifecycle attempts;
- preflight checks HTTPS context, geolocation, IndexedDB, permission state and available browser storage before start.

### 3. Pilot UX is safer and narrower

Implemented:

- browser `prompt`/`confirm` calls were removed;
- reusable modal decisions provide focus management, Escape handling, explicit consequence text, reasons, validation and busy protection;
- failed operations do not close dialogs or clear entered data as if successful;
- `PILOT_CORE` hides advanced navigation/modules by default while preserving them behind the product-mode switch;
- dashboard priority is active work, actions requiring review and publication.

### 4. High-volume reads are bounded

Implemented validated limits for work sessions, operations, evidence, audit history and report history. Repository queries use `setMaxResults` rather than loading complete settlement history. Invalid zero, negative and oversized limits return stable `LIST_LIMIT_INVALID`.

### 5. Observability and operator diagnostics

Implemented:

- Micrometer/Prometheus exposure;
- one refresh query for low-cardinality operational gauges: active sessions, lost GPS, coverage backlog, notification backlog/failures, media reconciliation backlog and unpublished completed sessions;
- refresh timestamp, HTTP latency histograms and application tag;
- request-ID in the console log pattern;
- SYSTEM_ADMIN diagnostics endpoint combining health and operational snapshot;
- Prometheus rules and a compact Grafana pilot dashboard;
- production nginx blocks public actuator/Prometheus access while the internal monitoring network can scrape backend metrics.

### 6. Verified database + local-media recovery bundle

Implemented:

- short backend stop for one consistent PostgreSQL/local-media recovery point;
- custom-format PostgreSQL dump plus immutable media archive;
- SHA-256 manifest and archive/dump readability verification before publication;
- duplicate-run lock and retention;
- restore requires `CONFIRM_RESTORE=RESTORE`, verifies the bundle first, uses `--single-transaction --exit-on-error`, replaces local media while backend is stopped and waits for readiness;
- scripts resolve database identity from the running database container rather than assuming defaults;
- shell and PowerShell paths support an explicit Compose env file;
- systemd service loads `/opt/snowops/.env.prod`;
- the bundle script fails closed for S3/external media until a separately verified object-storage backup policy exists.

### 7. Build, CI and deployment hardening

Implemented:

- SHA-512-verified Maven Wrapper bootstrap;
- unified local verification scripts;
- PostGIS Testcontainers image aligned with production 17/3.5;
- CI gates for static contracts, Maven verify, frontend tests/typecheck/build, Trivy source/image scans, full Compose acceptance, synthetic smoke/QA, desktop + Pixel-size Playwright scenarios and backup/restore rehearsal;
- backend and frontend containers run non-root;
- production app containers use read-only roots, tmpfs, no-new-privileges, dropped capabilities, PID/memory boundaries and graceful shutdown;
- TLS nginx gets only the capabilities required to bind 80/443, read restricted certificate files and drop worker privileges;
- direct frontend dependency versions are exact and Leaflet types are local, avoiding an unavailable external type package.

## Verification completed in this environment

- static repository contracts: PASS;
- frontend runtime tests: 6/6 PASS;
- frontend permission tests: 4/4 PASS;
- durable driver command tests: 3/3 PASS;
- TypeScript/TSX parser pass for application, tests and E2E sources: PASS;
- YAML/JSON/XML parsing: PASS;
- shell syntax for all shell scripts: PASS;
- Java parser-style diagnostic scan: no Java syntax-category errors;
- archive integrity and post-package file-hash comparison are performed during assembly.

## Not executable in this environment

The following gates are implemented in CI but could not be executed locally because the environment has no Docker daemon and cannot resolve Maven/npm dependencies:

- Maven/JUnit/Testcontainers and live Flyway/PostGIS;
- `tsc -b`, Vite production build and actual Playwright browser execution;
- Docker/Compose, Redis and storage integration;
- live backup/restore rehearsal;
- PowerShell execution.

A committed `frontend/package-lock.json` could not be generated because both the configured package registry and public registry were unreachable. Direct dependencies are exactly pinned and CI resolves a lock before `npm ci`, but committing the generated lock remains a required action once a dependency registry is reachable. No lockfile was fabricated manually.

## Testing policy

Real user and field testing is deliberately not requested for intermediate hardening releases. Until the final assembled MVP, GPS/offline/device risks are checked only through code review, unit/integration tests, synthetic routes, network-loss simulation and desktop/mobile browser automation. One real user/field validation gate belongs only to the final MVP.

## Status

v23 is a pilot-candidate source release, not a production-certification claim. It closes the identified code/configuration/UX/operations package that can be implemented without field use. The remaining release evidence is runtime execution of the already-defined CI/Compose gates in an environment with dependency and container access, followed later by one final MVP validation rather than repeated intermediate field runs.
