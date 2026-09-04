# SnowOps v38 — Result Delivery and Public Clarity

## Scope

v38 completes the second half of the first-snowfall sales flow: a completed run no longer ends in a technical status. The chairman receives an actionable Telegram card, residents see a plain-language street status, and the published result can be sent to a residents chat in one action.

## Implemented

### Actionable Telegram delivery

- notification payloads now carry validated HTTP(S) actions instead of only plain text;
- Telegram delivery uses JSON `sendMessage` and generates an inline keyboard;
- after completion the chairman receives coverage, unresolved segment count, calculated cost and a direct `Open result` action;
- after publication the message contains `Open report` and `Send to residents` actions;
- generated links use the verified `SNOWOPS_FRONTEND_ORIGIN` and reject non-HTTP(S) or credential-bearing URLs;
- webhook deliveries retain the same structured payload and immutable outbox/DLQ lineage.

### Public result designed for residents

- the public API now returns a stable road summary and prepared share text;
- the first screen answers how many roads are passed, active, pending and requiring attention;
- map wording was simplified from internal coverage terminology to resident-facing statuses;
- disputed, blocked and unconfirmed roads are listed separately with explicit non-accusatory wording;
- sharing uses the native device share sheet when available and clipboard fallback otherwise;
- the chairman can send the same prepared message from First Snowfall and Settlement Home.

### Activation pilot publication boundary

- an activation run remains `TEST` and stays excluded from official season aggregates;
- a published TEST report is public only when the session is the `first_session` of an `ActivationCampaign`;
- unrelated TEST sessions remain inaccessible through the public API;
- the settlement current page exposes the activation report only while the product is in `FIRST_SNOWFALL`; a direct immutable report link remains available after conversion.

## Data model

v38 is schema-neutral. Flyway head remains `V50__first_snowfall_activation.sql`.

## Deliberately deferred

- resident issue submission and deduplication;
- corrective run creation from a resident issue;
- pilot value/ROI report and paid conversion workflow;
- multi-site dashboard for management companies;
- municipal telemetry and dispatching.

## Verification boundary

Only source-level and archive-integrity checks are performed in this pass. Compilation, tests, migrations, PostgreSQL/PostGIS, Docker, browsers, mobile devices and real Telegram delivery remain part of the dedicated pre-MVP gate.
