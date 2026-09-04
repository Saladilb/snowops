# SnowOps v28 — operation aggregate and command replay integrity

## Goal

This pass closes two production correctness gaps in the core evidence lifecycle without adding a new business module or requiring an intermediate field route.

## Delivered

### One operation, one settlement and weather boundary

- Existing operations are loaded with a pessimistic write lock before accepting another session.
- The closed-operation check and first weather binding now execute under the same lock, removing the race between parallel session-creation requests.
- When an operation has no weather yet, the first explicit session weather is written to the parent operation and inherited by all following sessions.
- Flyway V43 validates legacy rows, repairs the safe legacy case where one consistent child weather was never copied to the parent, and fails rather than guessing when an operation contains conflicting weather events.
- Database triggers reject cross-settlement weather, cross-settlement operation links, split-weather sessions and mutation of an already bound operation weather.

### Replay-safe critical administrative commands

- Server idempotency receipts now cover start, pause, completion, cancellation, driver-link rotation/revocation and recalculation.
- Publication, correcting report revisions, report revocation and manual coverage decisions use the same encrypted receipt mechanism.
- Retrying after a lost HTTP response returns the original DTO instead of running the state transition or creating another report revision again.
- Added receipt support for successful `204 No Content` commands, so report revocation is replay-safe without changing its HTTP contract.
- Request hashes still prevent reusing one key for different command content, and receipts retain the existing bounded 24-hour lifetime.

### Regression protection

- Added a focused service test for locked first-weather binding.
- Added v28 cross-layer contracts for controller idempotency coverage, write locking and V43 database invariants.
- Extended static repository contracts so removal of any critical lifecycle receipt or aggregate guard fails the cheap local gate.

## Verification in the artifact-building environment

Passed:

- fail-closed npm lock verification;
- dependency-free frontend and cross-layer tests: 31/31;
- static repository contracts: 38 Flyway migrations and 29 JPA models;
- JSON/YAML parsing;
- shell and JavaScript syntax checks;
- TypeScript/TSX parser pass: 43 files;
- JDK compiler parser pass: 161 Java files;
- archive integrity, clean extraction and per-file SHA-256 comparison.

Not executable locally:

- Maven unit and Testcontainers/PostGIS suite, because Maven artifacts could not be resolved from the isolated environment;
- clean `npm ci`, TypeScript typecheck and Vite build, because registry access is unavailable;
- Docker/Compose, Chromium acceptance, image scanning and backup/restore rehearsal, because Docker is not installed.

All remain mandatory fail-closed CI steps. No real user, driver or field route was requested or performed.
