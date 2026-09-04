# SnowOps v18 — local lifecycle, coverage and abuse hardening

## Scope

This pass audited the v17 archive as a standalone codebase and changed only issues that could be confirmed locally without inventing runtime results. The primary goal was to prevent asynchronous GPS coverage work from invalidating an already reviewed financial/report state. Secondary work hardened storage reconciliation and rate limiting.

## Confirmed defects fixed

### 1. Delayed coverage could mutate a reviewed session

The coverage worker previously claimed `REVIEWED` sessions. A dirty flag left after synchronous completion/review could therefore cause automatic coverage to change after administrative approval, while the approved cost and report state remained stale.

v18:

- claims only `ACTIVE`, `PAUSED` and `COMPLETED` sessions;
- rechecks the claim owner, lease and GPS generation after taking the work-session row lock;
- refuses to calculate a final/reviewed session;
- immediately releases stale claims instead of waiting for lease expiry;
- claims one session immediately before calculation rather than reserving a large batch in advance.

### 2. Synchronous calculation did not consume its dirty generation

Completion, manual recalculation and administrative review calculated coverage synchronously but did not reliably clear the exact GPS generation they had consumed. The old worker could run again.

v18 captures the current generation and clears the dirty marker only for that generation. It also clears any delayed-worker claim.

### 3. Native SQL and the managed JPA entity could disagree

The native dirty-flag update changed the database row while the managed `WorkSession` still held the old `coverage_recalc_requested_at`. A later Hibernate flush of comments/status could restore the stale marker.

v18 updates both the database scheduling columns and the managed entity (`coverageRecalcRequestedAt` / `coverageRecalculatedAt`) in the same locked transaction.

### 4. Review/publication lacked a database coverage barrier

Migration `V34__coverage_review_barrier.sql` prevents transition to `REVIEWED` or `PUBLISHED` while coverage recalculation is pending. The Java publication path also fails closed with `COVERAGE_RECALCULATION_PENDING`.

### 5. First-stage large financial approval did not fully freeze driver input

The first of two approvers revoked links/cookies but left the work session `COMPLETED`. A request that had resolved its cookie immediately before revocation could wait for the row lock and then append GPS because `COMPLETED` still permits offline buffer upload.

The first approval now transitions the session to `REVIEWED` while the cost remains `PENDING_REVIEW`. The second user confirms the financial decision, but GPS/evidence input is already frozen by the work-session state.

### 6. One failed media object stopped the reconciliation batch

`MediaStorageFinalizer` now records failure/backoff for the failed object and continues with independent STAGING/DELETE_PENDING objects in the same run.

### 7. Redis rate-limit increment and expiry were not atomic

A process failure between `INCR` and `EXPIRE` could leave a permanent Redis counter. v18 uses one Lua script (`INCR` + `PEXPIRE`) atomically.

### 8. Local rate-limit fallback could grow under unique-key floods

The fallback now has a hard 10,000-key bound, removes expired windows and evicts the earliest-expiring windows when needed.

### 9. Resource-varying requests bypassed per-IP throttling

Public settlement/session/evidence endpoints and driver bootstrap/session/evidence endpoints now use both:

- a shared per-IP bucket;
- a narrower IP + resource/credential fingerprint bucket.

Random slugs, UUIDs, tokens or cookies can no longer reset the only active bucket.

### 10. Safe driver responses could be cached

The driver request guard now runs for every `/api/driver/**` method. GET remains exempt from the custom mutating-request header, but all driver responses receive `Cache-Control: no-store` and `Pragma: no-cache`.

## Tests and permanent contracts added

- `CoverageRecalculationServiceTest` for stale claims and reviewed-session protection;
- `WorkSessionReviewServiceTest` coverage synchronization, publication fail-closed behavior and two-stage review freeze;
- `FlywayPostgisIT` coverage barrier checks for both review and publication;
- `MediaStorageFinalizerTest` batch continuation after one failed object;
- `RateLimitServiceTest` bounded local fallback;
- `DriverRequestGuardFilterTest` no-store behavior for safe driver reads;
- expanded `scripts/static_contracts.py` checks for V34, coverage claim discipline, Redis atomic expiry, bounded fallback and global IP buckets.

## Local verification completed

- static repository contracts;
- duplicate Flyway version and JPA-column/migration checks;
- YAML parsing for Spring, Compose and GitHub Actions files;
- Maven POM XML parsing;
- TypeScript/TSX parser check;
- Java lexical structure check for production and test sources;
- `git diff --check`;
- ZIP integrity and post-extraction contract recheck (performed during artifact packaging).

## Runtime checks not claimed

The environment does not contain Maven, Docker, PostgreSQL/PostGIS, Redis, MinIO or installed frontend dependencies. External npm/Maven dependency resolution is unavailable; an attempt to generate `package-lock.json` timed out. Therefore this pass does **not** claim:

- successful Maven compilation or test execution;
- actual Flyway V34 execution against PostgreSQL/PostGIS;
- Redis Lua execution against a real Redis server;
- Vite production build;
- Docker/Compose startup;
- S3/MinIO integration.

These remain mandatory CI/deployment checks before a production rollout.
