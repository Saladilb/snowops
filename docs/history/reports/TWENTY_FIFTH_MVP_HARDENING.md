# SnowOps v25 — final pre-MVP reliability hardening

## Goal

Close the remaining confirmed pre-MVP defects without adding product scope and without requiring intermediate field or user testing.

## Closed defects

### Remote driver stop

- Driver heartbeat returns the authoritative work-session status and completion time.
- A remote pause, completion, review, publication or cancellation immediately stops browser geolocation, camera capture and wake lock after connectivity returns; a page reload is not required.
- Buffered GPS is retained for a remotely completed session while the backend still accepts driver backfill, and is removed only after exact server receipts or after the driver-write boundary is closed.

### Strict GPS and evidence boundaries

- Ingest, coverage, quality counters, previous/next-point speed checks, public current-road selection and administrative track reads accept only the actual `startedAt—endedAt` interval and exclude every explicit pause.
- Photos and full video intervals must fit inside the work interval and must not overlap a pause.
- Video evidence preserves the real recording start and measured duration rather than the upload time.

### Durable action and GPS idempotency

- Unfinished administrative actions keep one idempotency key across network loss, response loss, retry and page reload; the key is released only after a confirmed result or a non-retryable rejection.
- GPS batches use RFC 4122 v4 UUIDs, a browser/server canonical SHA-256 payload digest and persistent database receipts.
- The phone removes a GPS batch only after receipt ID, batch ID, payload hash and point count are verified exactly.
- Reusing a batch UUID for different content fails closed.

### Final system-administrator guard

- Application transitions that may remove the last active `SYSTEM_ADMIN` are serialized by a transaction advisory lock.
- Deferred database constraint triggers enforce the invariant for direct SQL and concurrent transactions as well.

### Reproducible Maven and container artifacts

- Maven Wrapper configuration pins Apache Maven 3.9.11 and its SHA-256; launchers never fall back to an arbitrary system Maven.
- CI builds backend and frontend images once, records their immutable image IDs, scans those exact images, exports one checksummed OCI/Docker bundle and reuses it with `--no-build` for normal and production acceptance.
- Production browser acceptance runs through the same TLS/CSP nginx edge and the same frontend/backend images.

## Verification policy

No real-user or field route was used. Intermediate verification consists of static contracts, dependency-free frontend tests, cross-language GPS digest fixtures, source parsing, configuration validation and CI gates for Maven/PostGIS, npm/Vite, Docker/Compose and browser execution.
