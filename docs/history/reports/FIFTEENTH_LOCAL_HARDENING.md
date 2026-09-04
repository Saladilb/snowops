# SnowOps v15 — local concurrency and transaction hardening

## Scope

This revision was built directly from the delivered `snowops_fixed_v14.zip`. It focuses on confirmed runtime risks that can be closed locally without PostgreSQL, Redis, MinIO, Maven Central or npm registry access.

## Notification outbox lease safety

The dispatcher previously claimed up to 50 rows at once with one lease deadline and then sent them sequentially. With a 20-second remote timeout, later rows could lose their lease before processing; a delivery whose lease expired during a slow send could be sent by another backend instance as well.

v15 now:

- claims exactly one notification immediately before its remote send;
- repeats this bounded by `snowops.notifications.dispatch-batch-size`;
- enforces a minimum 60-second claim lease, leaving safety margin over the HTTP timeout;
- retains the existing worker ownership check when persisting delivery/failure state;
- adds a regression test and a permanent static repository contract.

## Weather provider transaction boundaries

`WeatherProviderService.importRecent()` previously kept a Spring transaction and JDBC connection open while waiting for Open-Meteo.

v15 splits the operation into three explicit phases:

1. a short read-only transaction captures settlement coordinates;
2. HTTP fetch and JSON parsing happen without a database transaction;
3. a short write transaction locks the settlement, performs provider-key deduplication, saves the weather event and writes audit history.

This also serializes concurrent imports for one settlement so two identical provider responses cannot race through the application-level deduplication check.

## Driver-session contention reduction

Driver session resolution previously used `PESSIMISTIC_WRITE` and updated `last_seen_at` for every session read, GPS batch and heartbeat. Requests from one phone therefore serialized on the same row even though the lock ended before the actual work-session mutation began.

v15 now:

- resolves active driver sessions without a pessimistic write lock;
- writes `last_seen_at` only when it is older than a configurable interval;
- uses a conditional update that rechecks expiry and revocation;
- adds `SNOWOPS_DRIVER_SESSION_LAST_SEEN_WRITE_INTERVAL_SECONDS`, default 60 seconds;
- adds tests for stale and fresh timestamps.

## Post-commit media finalization

Media finalization runs after the upload transaction commits. An exception thrown from the after-commit callback previously propagated to the HTTP request even though the evidence row and storage-outbox row were already committed. A client could then retry a successful upload.

v15 catches and logs post-commit finalization failures. The storage object remains in `STAGING` and the existing reconciliation worker retries it. The committed upload is no longer misreported as a failed transaction.

## Corrected report summaries

Corrected snapshots already contained updated comments, but replacement `Report.summary` values were built by appending the correction reason to the old summary. API consumers reading `ReportView.summary` could therefore see text inconsistent with the signed corrected snapshot.

v15 regenerates ADMIN, PUBLIC and CONTRACTOR summaries from the corrected snapshot, its frozen metrics and frozen cost values.

## Permanent checks added

`scripts/static_contracts.py` now fails when:

- weather HTTP is moved back inside one `@Transactional` method;
- notification delivery claims a large batch before remote sends;
- driver session resolution reintroduces a pessimistic write lock;
- last-seen write throttling disappears;
- after-commit media failure handling disappears;
- corrected reports stop regenerating summaries from corrected snapshots.

## Local verification completed

- `python3 scripts/static_contracts.py`
- Python byte-compilation for static contracts
- YAML parsing for Spring, Compose and GitHub Actions files
- XML parsing for `backend/pom.xml`
- `git diff --check`
- Java parser/diagnostic scan: no syntax, delimiter, duplicate-definition or unreachable-statement diagnostics; remaining diagnostics are caused by unavailable Spring/Jakarta/Lombok dependencies
- ZIP integrity check
- re-extraction of the final ZIP and repeated static-contract/YAML/XML checks

## Runtime verification still required

The local environment still does not provide Maven, Docker, PostgreSQL/PostGIS, Redis, MinIO or installed frontend dependencies. Package registries were unavailable/too slow, so v15 does not claim:

- successful Maven unit/integration test execution;
- real Flyway migration execution;
- Redis multi-instance delivery testing;
- real Open-Meteo integration testing;
- Vite production build;
- Docker image/Compose startup;
- a generated frontend `package-lock.json`.

The frontend lockfile remains the main reproducibility item that requires a working npm registry/cache.
