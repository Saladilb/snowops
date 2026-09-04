# SnowOps v16 — signed public history and coverage consistency

## Scope

This revision was built directly from the delivered `snowops_fixed_v15.zip`. It closes confirmed integrity gaps that were still locally reproducible after v15. No production claim in this document relies on unavailable Maven, PostgreSQL, Docker, Redis, MinIO or npm registry execution.

## Public reports now fail closed

A `PUBLISHED` work session could previously fall back to current mutable coverage, cost and evidence rows when its signed shared snapshot was missing. That contradicted the immutable-report guarantee: later catalog or moderation changes could be rendered as if they had existed at publication time.

v16 now:

- renders a published public session only from a shared HMAC-signed `report_snapshots` document;
- returns `PUBLISHED_REPORT_SNAPSHOT_UNAVAILABLE` instead of rebuilding a publication from live tables;
- excludes unsigned legacy reports from current/history public queries;
- requires direct public session requests to reference a shared signed snapshot;
- keeps live-map rendering only for non-published operational states.

Legacy SHA-only reports remain in the database for historical/admin recovery, but are not presented as trustworthy current public publications. They must be migrated by creating a corrected shared-snapshot revision.

## Evidence membership is fail closed

Snapshot schemas before v6 did not contain a signed evidence manifest. Public media membership was previously reconstructed from live `evidence_media` rows for those reports.

v16 no longer does that:

- schema v6+ evidence must be present in the signed manifest;
- schema v1–v5 exposes no public evidence;
- direct media access requires a shared snapshot and an exact signed match for ID, SHA-256, MIME type, size, media type and capture time;
- missing or legacy manifests deny access rather than guessing.

## Snapshot scope and revision validation

A valid signed snapshot must not be attachable to a report from another session, settlement or revision.

Java validation now checks:

- report work-session ID against snapshot-document work-session ID;
- document and report revision equality;
- JSON session ID and settlement ID against the owning entity graph;
- JSON schema version against the document schema version;
- JSON publication timestamp and actor against document metadata;
- shared snapshot predecessor scope and consecutive revision when a predecessor exists;
- report checksum/version metadata against the shared document.

SHA-256 and HMAC comparisons now use `MessageDigest.isEqual` rather than ordinary string equality.

Migration `V31__signed_snapshot_scope_and_public_fail_closed.sql` adds database enforcement:

- new `PUBLISHED` reports require a shared signed snapshot;
- `reports.report_snapshot_id` must point to the same work session and revision;
- snapshot predecessor links must remain in the same session and be exactly the preceding revision;
- revision >1 may omit a predecessor only as the first shared snapshot bridging a legacy SHA-only report.

## Manual coverage actor correctness

`WorkSessionReviewService.overrideCoverage()` previously called the compatibility overload that recorded every manual decision as `override_by = 'admin'`, even when another authenticated user performed the action.

v16 passes the normalized authenticated username into `CoverageService`. The coverage row and audit history now identify the real actor.

## Season aggregate consistency

Season-level priority/residential coverage previously aggregated `segment_coverages.coverage_percent`, which is the automatic GPS percentage. A manually finalised road could therefore show:

- 91% automatic coverage in the season aggregate;
- `NOT_COVERED` in the signed report.

The aggregate SQL now uses the same final-decision semantics as signed snapshots:

- manual `COVERED` = 100%;
- manual `NOT_COVERED`, `UNREACHABLE` or `IGNORED` = 0%;
- manual `PARTIALLY_COVERED`/`DISPUTED` retains the automatic percentage;
- automatic decisions use `automatic_coverage_percent` with compatibility fallback.

## Regression coverage added

Added or expanded tests for:

- public-page refusal when a published session lacks a shared signed snapshot;
- denial of evidence from a pre-v6 snapshot;
- signed snapshot tampering;
- cross-session snapshot linkage;
- cross-revision snapshot linkage;
- signed JSON containing another settlement identity;
- authenticated actor propagation for manual coverage override;
- Flyway/PostgreSQL rejection of unsigned new publications;
- database rejection of cross-session/cross-revision report links;
- database rejection of invalid snapshot predecessor chains.

## Permanent static contracts

`scripts/static_contracts.py` now fails if:

- published public pages regain a live-table fallback;
- legacy snapshot evidence is exposed;
- public current/history queries include unsigned reports;
- snapshot scope validation disappears;
- hash/HMAC comparisons stop being constant-time;
- manual coverage actor propagation disappears;
- season aggregates ignore final manual decisions;
- V31 scope/chain triggers disappear.

## Local verification completed

- `python3 scripts/static_contracts.py` — passed: 26 migrations, 29 models;
- Python byte-compilation of static contracts;
- all repository YAML files parsed;
- `backend/pom.xml` parsed as XML;
- TypeScript parser scan — 29 files, no syntax errors;
- Java `javac` parser/diagnostic scan — no syntax/delimiter diagnostics; unresolved external libraries remain expected;
- `git diff --check`;
- final ZIP integrity check and repeat of static/YAML/XML/TypeScript checks after re-extraction.

## Runtime verification still required

The environment still cannot honestly confirm:

- Maven unit and integration tests;
- real Flyway V31 execution against PostgreSQL/PostGIS;
- a production Vite build with installed dependencies;
- Docker/Compose startup;
- Redis multi-instance behaviour;
- MinIO/S3 integration;
- a generated frontend lockfile from npm registry/cache.

Those items remain deployment-environment gates, not claimed local results.
