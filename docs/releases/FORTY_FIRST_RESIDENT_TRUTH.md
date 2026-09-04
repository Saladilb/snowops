# SnowOps v41 — Resident Resolution and Repeat Truth

v41 closes the remaining confirmed non-city P1 findings from the v40 review without adding municipal dispatching, city telemetry or a new product module.

## Resolution truth

- Publication of a targeted run does not itself prove that a resident problem was fixed.
- Automatic resolution requires final `COVERED` status for the issue road.
- A manager can explicitly close an issue with separate internal and anonymized public explanations.
- Inconclusive repeats keep the issue open and permit a new targeted run.

## Resource and financial truth

- Vehicle and contractor must match the vehicle assignment.
- REAL runs cannot receive a synthetic 1-ruble tariff.
- Active contractor tariffs remain authoritative.
- TEST runs may be explicitly non-billable with a zero hourly rate.
- Suggested source sessions are limited to the active season or a recent 120-day window.

## Upgrade and activation safety

- V53 adds a separate public resolution field.
- Public resident photos from pre-v41 rows are revoked. Raw descriptions copied by V52 are replaced with generic non-identifying text.
- An active `SEASON_ACTIVE` campaign cannot be restarted as `FIRST_SNOWFALL`.

## Verification boundary

This is a source-only pre-MVP candidate. No compilation, automated tests, Flyway runtime, PostgreSQL/PostGIS, Docker, browser/mobile, Telegram, object-storage, concurrency or load verification is claimed.
