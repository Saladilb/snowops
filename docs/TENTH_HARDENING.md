# SnowOps v10 hardening

## Delivery status

This archive is a persisted source snapshot built from `snowops_fixed_v9.zip`.
The v9 baseline is commit `0c58395`; the v10 source changes are stored in the next commit.

## Implemented source changes

- deferred/batch coverage recalculation instead of synchronous full recalculation after every GPS batch;
- GPS point quality classification and telemetry anti-spoofing checks;
- frozen work-session road scope;
- separation of automatic coverage evidence and final/manual decision;
- multi-vehicle work operations;
- contractor rates, night billing, budgets, materials, incidents, claims/disputes;
- strict APPROVED/ADJUSTED financial invariants and second approval for large deviations;
- report revisions, revocation and supersession without rewriting prior history;
- shared HMAC-signed report snapshot documents;
- one-time driver-link exchange for HttpOnly driver sessions;
- user security-version invalidation and login protection;
- optimistic-locking columns and immutable-history database guards;
- streaming media storage, staging/finalization, reconciliation, local and S3-compatible backends;
- PWA manifest/service worker, Wake Lock, heartbeat and GPS-health handling;
- notification outbox with Telegram/webhook dispatchers;
- weather-provider metadata/import and restricted OSM preview integration;
- season aggregates, retention enforcement and geography indexes;
- CI workflow additions for Docker image builds.

## Database migrations

Added migrations `V17` through `V26`.

## Validation limits

The source tree was preserved and packaged even though full Maven, npm/Vite, Docker and live PostGIS validation could not be completed in the current runtime. Treat this package as a source delivery requiring a normal CI run before production deployment.
