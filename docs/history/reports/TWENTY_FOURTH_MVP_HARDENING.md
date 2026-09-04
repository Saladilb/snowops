# SnowOps v24 — MVP reliability and production-gate hardening

## Goal

Close the remaining mandatory defects identified after v23 without adding product scope or requiring intermediate real-user/field checks.

## Closed defects

### Driver offline lifecycle

- Lifecycle commands moved from `localStorage` to a dedicated IndexedDB database.
- A pause/completion command is persisted before geolocation, camera and wake-lock activity stop.
- Pending GPS writes are drained; eligible GPS is uploaded before the lifecycle command.
- Reload/reconnect retries preserve the command and attempt count.
- A remotely completed session keeps buffered GPS while the backend still permits driver writes; data is purged only at `REVIEWED`, `PUBLISHED` or `CANCELLED`.
- Late geolocation callbacks and points after the command timestamp are rejected locally.

### GPS calculation boundary

Every coverage/matching/quality query now accepts only points inside the actual work-session interval. The existing ingest tolerance can no longer leak pre-start or post-completion points into coverage.

### Concurrency and duplicate commands

- Migration V38 adds persistent idempotency receipts with request hashes, AES-GCM encrypted completed response snapshots, expiry and bounded cleanup; driver bootstrap links are never stored as plaintext receipts.
- Work-session creation, operation creation, administrative review, incident resolution and dispute resolution require a valid `Idempotency-Key`.
- Review, coverage override, settlement settings, incident resolution and dispute resolution require the entity version shown to the client.
- A stale decision fails as `409 STALE_WRITE` after the entity is locked; it does not overwrite newer work.
- CORS explicitly allows `Idempotency-Key` for split-origin development/deployment.

### Reproducible release gate

- Exact direct frontend versions and npm lockfile v3 are committed.
- CI, Docker and local verification fail when the lockfile is absent and use `npm ci`; they never synthesize a dependency graph.
- Browser acceptance runs through Chromium DevTools Protocol without Playwright dependencies.
- CI includes normal Compose acceptance and a separate production-like contour.

### Production bootstrap and TLS

- A fresh historical database can replace only the active unsafe demo administrator password from a mounted secret.
- Production still fails closed if any active noop/demo password remains.
- Initial ACME issuance, renewal, nginx validation/reload and expiry-window failure are scripted and schedulable through systemd.

### Backup and restore

- Local DB and media are captured at one backend-stopped recovery point.
- Media archives reject traversal, symbolic links and other non-regular entries.
- Restore builds a staged database and staged media tree, swaps both only after validation, checks readiness and rolls both halves back on failure.
- The old non-atomic PowerShell restore is disabled.
- Production backup requires an off-host destination; uploaded objects are read back and verified against SHA-256 before success is reported.

## Automated checks included

- backend unit/PostGIS integration gate via Maven Wrapper in CI;
- frontend runtime, permissions and durable-command tests;
- TypeScript typecheck/build in CI;
- synthetic API/GPS smoke and hard lifecycle QA;
- desktop/mobile Chromium acceptance;
- destructive backup/restore rehearsal;
- production Compose validation, TLS/health checks and container hardening assertions;
- source, dependency and image vulnerability scans.

## Explicit verification limits of the local v24 build environment

The local environment used to assemble v24 had no Docker daemon and could not resolve Maven Central or the configured npm registry. Therefore Maven/Testcontainers, Docker/Compose, full `npm ci` build and Chromium runtime were not executed locally. Their fail-closed commands and CI gates are included; local static contracts, frontend dependency-free tests, lockfile consistency, source parsing, YAML/shell validation and archive verification were executed.
