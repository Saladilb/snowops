# SnowOps v39 — Resident Response and Public Control

v39 closes the remaining non-municipal product gaps after the first-snowfall and result-delivery passes. It does not add city dispatching, RNIS/Wialon integrations, district hierarchy or municipal SLA workflows.

## Product result

- Residents can report a winter problem against a road, optionally attach a photo and track the result by public code.
- Equal reports on the same road and issue type are merged into one task with a support counter; later duplicates cannot overwrite the manager-moderated public description.
- New user-generated text is not published before the manager confirms it.
- A manager can confirm, reject, resolve or create a bounded repeat run from an issue.
- Repeat work is a new immutable session with one frozen road, not a rewrite of the original run; a pilot TEST run remains TEST, while an official REAL run remains REAL.
- The settlement home page surfaces new resident issues as an urgent action.
- Public visibility can be limited to status only, status and evidence, status and finance, or full disclosure; resident photos follow the same evidence boundary.
- The public page opens in a compact mode by default and handles an empty winter plan without a false 0/0 success.
- Public responses get short-lived HTTP caching to reduce polling pressure, while the public issue POST has a narrow CSRF exemption and retains rate limiting.
- The contractor view explains accepted amounts, pending decisions and disputed work.
- Organizations with multiple territories receive a basic portfolio summary without introducing city-scale dispatching.
- The first-snowfall result now includes a clearly labelled season-price hypothesis and records the decision to continue without pretending to collect payment. Read-only activation status no longer takes write locks, and ambiguous existing plans or vehicles are never selected silently.

## Data boundary

Flyway head advances to `V51__resident_issues_and_public_profiles.sql`.

## Verification boundary

This is a source-only pre-MVP candidate. Compilation, tests, Flyway execution, PostgreSQL/PostGIS, browser/mobile, Telegram, object storage and load behaviour remain part of the later pre-MVP gate.
