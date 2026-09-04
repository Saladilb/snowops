# SnowOps v14 — local report/evidence hardening

## Scope

This revision was built directly from the delivered `snowops_fixed_v13.zip`. It focuses on report correction integrity, immutable publication evidence and remaining financial approval bypasses that can be closed without external services.

## Corrected report chain

- Rebuilt `uk_reports_current_type` so only active `DRAFT`/`PUBLISHED` rows occupy the current-report slot. Historical `REPLACED`, `REVOKED` and `ARCHIVED` rows no longer block a new revision.
- Changed correction persistence to a safe two-phase flow: transition the old revision, insert the new revision, then fill `replaced_by_report_id`.
- Added a deferred PostgreSQL constraint trigger that verifies at commit that every `REPLACED` report points to a later report of the same session/type and that the new row points back with `supersedes_report_id`.
- Made terminal report rows immutable apart from the explicit one-time replacement-link completion and the existing audited `ARCHIVED -> REVOKED` legal/emergency path.
- Made `report_snapshots` append-only at the database layer.

## Frozen public evidence

- Bumped the signed snapshot schema to version 6.
- Added a frozen evidence manifest to the shared HMAC-signed snapshot: ID, frozen road name, media/capture type, timestamp, MIME type, size, SHA-256 and expiry.
- Evidence road names are taken from `work_session_road_scope`, not the mutable road catalog.
- Public pages and direct media URLs use the signed evidence manifest. A later approval cannot silently add media to an already-published report; an audited corrected revision is required.
- Later moderation/retention may redact or expire a previously published item without rewriting signed history.
- Snapshot v6 fails closed when the evidence manifest is missing.
- Direct media access verifies immutable live metadata against the signed manifest before loading storage content.

## Evidence and storage tamper protection

Migration V30 adds database triggers that:

- reject evidence insertion after publication;
- reject deletion of evidence belonging to published history;
- freeze work session, road, vehicle, media type, capture source, capture time/location, MIME type, size, storage key, SHA-256 and storage-object relation;
- keep moderation, visibility and retention lifecycle fields changeable;
- freeze storage key/backend/expected SHA-256/expected size for storage objects referenced by published evidence.

Browser uploads no longer accept a client-provided capture source and are always classified by the server as `PHONE_WEB`.

## Financial safeguards

- Generic corrected-report requests can no longer modify approved amount, approval status or adjustment reason. They fail closed with `PUBLISHED_FINANCE_CORRECTION_REQUIRES_APPROVAL_WORKFLOW` rather than bypassing the normal financial approval process.
- Second approval of a large review adjustment must confirm both the same amount and the same reason.
- Second approval of a dispute resolution must confirm both the same amount and the same resolution text.

A dedicated append-only post-publication financial correction workflow is still a separate future feature. v14 deliberately blocks unsafe mutation rather than pretending that an ordinary report-comment correction is sufficient financial authorization.

## Other correctness fixes

- Road-edit history checks now recognize shared `report_snapshots`; they no longer rely only on legacy per-report JSON columns.
- Correcting a report refreshes the public evidence manifest from currently approved pre-existing evidence while preserving frozen road names.
- Added regression coverage for frozen evidence, fail-closed evidence access, valid corrected-report chains, missing replacement links, terminal history, append-only snapshots and immutable evidence/storage identity.
- Expanded `scripts/static_contracts.py` so the new invariants become permanent CI contracts.
- Updated README and production runbook.

## Local verification completed

- `python3 scripts/static_contracts.py`
- `git diff --check`
- YAML parsing for Spring, Compose and CI files
- XML parsing for `backend/pom.xml`
- Python byte-compilation
- Java parser-level `javac` scan of production and test sources: no syntax diagnostics; only unavailable dependency/symbol diagnostics
- TypeScript parser-level scan: no syntax diagnostics; unavailable npm module/type diagnostics only
- final ZIP integrity check
- re-extraction of the packaged ZIP and re-run of static contracts

## Runtime verification unavailable in this environment

The environment does not provide Maven, Docker, PostgreSQL/PostGIS, Redis, MinIO or installed npm dependencies, and external package registries are unavailable. Therefore this revision does not claim:

- successful Maven unit/integration test execution;
- real Flyway V13 -> V14 migration against PostgreSQL/PostGIS;
- Testcontainers execution;
- Vite production build;
- Redis/MinIO integration;
- Docker image or Compose startup.

These remain mandatory before production deployment.
