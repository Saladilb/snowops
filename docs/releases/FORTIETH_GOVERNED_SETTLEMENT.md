# SnowOps v40 — Governed Settlement Lifecycle

v40 closes the confirmed non-city P1 findings from the v39 review without adding municipal dispatching or telemetry integrations.

## Resident governance

- Intake is configurable as disabled, published-result-only or always open.
- Resident photographs can be disabled independently.
- The original description remains internal; a manager creates a separate anonymized public description.
- Photograph publication requires a separate moderation decision.
- A complaint is linked only to the latest completed/reviewed/published session whose frozen scope contains the selected road.
- A targeted run can be created with explicit vehicle, contractor, weather basis and TEST/REAL mode when no relevant previous session exists.
- Targeted-run lifecycle events update the issue transactionally on start, cancel and publication. GET requests do not mutate state.

## Contractor and commercial truth

- Result publication is reported separately from contractor claim and financial approval.
- Pilot continuation records customer interest only.
- Commercial review, contract confirmation and active-season conversion require explicit system-admin transitions.
- Product mode changes to `SETTLEMENT` only after the contract-confirmed activation step.

## Data boundary

Flyway head advances to `V52__resident_issue_governance_and_commercial_lifecycle.sql`.

## Verification boundary

This is a source-only pre-MVP candidate. No compilation, test execution, Flyway runtime, PostgreSQL/PostGIS, Docker, browser/mobile, Telegram, object-storage or load verification is claimed.
