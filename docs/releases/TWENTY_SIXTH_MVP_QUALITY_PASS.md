# SnowOps v26 — MVP quality and observability pass

## Goal

This pass improves the current MVP candidate without adding another business module and without requiring an intermediate real-world route. It closes the most valuable remaining gaps from the independent v25 review: browser-level lifecycle evidence, product scorecard, alert delivery, accessibility, frontend maintainability, supply-chain evidence and current documentation.

## Delivered

### Browser and driver lifecycle

- The dependency-free CDP acceptance now executes a real driver lifecycle through the built UI: bootstrap link, consent, start, browser geolocation, GPS persistence, page reload, offline completion, reconnect and terminal confirmation.
- The same scenario is run through the production TLS/CSP edge by CI.
- Public, login, admin, driver and session-detail pages are checked for unnamed interactive controls.

### Product scorecard

- Added low-cardinality 30-day pilot metrics for completed sessions, published reports, driver consent, manual coverage decisions, final GPS `LOST` state and median publication delay.
- Sessions explicitly marked `[TEST]` or `[ТЕСТ]` are excluded.
- Invalid legacy publication timestamps cannot distort the publication-delay metric.
- The scorecard is exposed through Prometheus, Grafana and the system-admin diagnostics endpoint.
- Added an index supporting the bounded 30-day work-session cohort.

### Observability and alert delivery

- Added an optional hardened Alertmanager Compose overlay.
- Added an Alertmanager-ready Prometheus configuration and a safe example receiver configuration.
- Added an alert when product scorecard refresh becomes stale.
- Extended the Grafana dashboard with pilot outcome panels.

### Frontend maintainability and accessibility

- Extracted pending-command and synchronization diagnostics from the large driver page.
- Added live-region semantics for GPS, media and queued lifecycle commands.
- Added alert semantics for blocking driver warnings.
- Added automatic accessibility contracts.

### Supply-chain evidence

- Backend and frontend dependency SBOMs are generated in CI and included with the exact release-image bundle.
- Source scanning now includes vulnerabilities, secrets and misconfiguration and blocks high/critical findings.
- The same exact images are scanned and used by demo and production-like acceptance.
- Prometheus, Alertmanager and Compose overlay validation are mandatory CI steps.

### Documentation

- Added `docs/CURRENT_STATE.md` as the canonical product and release-gate description.
- Replaced the accumulated root-level hardening history with current concise instructions.
- Moved historical reports under `docs/history/reports/` without deleting them.
- Corrected production bootstrap, alerting and pilot scorecard instructions.

## Automated verification performed in the artifact-building environment

Passed:

- static repository contracts: 36 migrations and 29 JPA models;
- frontend dependency-free tests: 26/26;
- JavaScript E2E syntax;
- TypeScript/TSX parser pass;
- JSON and YAML parsing;
- shell syntax checks;
- archive integrity, clean extraction and per-file SHA-256 comparison.

Not executed locally because the environment has no Docker and cannot resolve external Maven/npm registries:

- Maven unit/Testcontainers/PostGIS suite;
- locked frontend installation, TypeScript typecheck and Vite production build;
- Docker Compose acceptance;
- Chromium runtime lifecycle acceptance;
- Prometheus/Alertmanager native validators;
- image scans and SBOM generation plugins.

These remain fail-closed steps in `.github/workflows/ci.yml`; v26 documentation does not claim that they passed locally.

## Intentional boundary

No real driver, user or field route was requested or performed. The first real route remains a single post-build MVP validation, not a gate for every engineering pass.
