# SnowOps v9 — Codebase and Trust-Layer Hardening

This release focuses on correctness, immutable commercial history, scoped access, maintainability, and operational traceability rather than expanding the product surface.

## Correctness fixes

- Removed the duplicated `GpsPointSource source` field from the GPS request model.
- Centralized work-session status transitions in an explicit state machine.
- Added structured domain errors, request IDs, client-address resolution, and safer error responses.
- Strengthened rate limiting and proxy-address handling.

## Immutable reports and financial history

- Published reports now capture an immutable JSON/HTML snapshot with SHA-256 integrity data.
- Snapshots include road names, geometry-derived values, priorities, weather basis, plan, contractor, vehicle, tariff rules, costs, and publication metadata.
- Added database-level protection against mutation of published history.
- Financial adjustments require an explicit reason and are audited.
- Added retention audit records for deleted raw GPS and media evidence.

## Access control

- Contractor access is restricted to assigned work sessions instead of general settlement visibility.
- Added administration for users, passwords, activation state, and memberships.
- Added contractor-specific and profile-facing frontend routes.

## Maintainability

- Split the former broad repository into focused data-access components.
- Extracted driver links, report snapshots, work-session queries, review/publication, road imports, user management, and state transitions into dedicated services.
- Split large frontend areas into smaller checklist, form, consent, GPS, media, storage, and user-management components.
- Moved GPS offline buffering to IndexedDB and stopped using the full driver token as a storage key.
- Separated demo Flyway data from production schema migrations.

## Coverage diagnostics

- Added diagnostic metadata for coverage decisions, including matching method, confidence details, point counts, distance, duration, low-accuracy observations, and GPS gaps.
- Public wording remains evidence-oriented: presence and passage are distinguished from guaranteed cleaning quality.

## Tests added or extended

- Work-session state transitions.
- Immutable report snapshot creation and integrity.
- Database-level published-history protection.
- Contractor and settlement access rules.
- User-management rules.
- Rate limiting and trusted client-address resolution.

## Packaging

The release archive excludes repository metadata, generated build output, dependency directories, runtime data, secrets, backups, certificates, and temporary caches.
