# SnowOps Recovered Pre-MVP candidate v44

SnowOps v44-recovered reconstructs the latest known functional behavior from the canonical v42 archive after the original v43/v44 temporary handoff was lost. It restores the confirmed v44 public-report/Telegram boundary without claiming bit-for-bit identity with the deleted original v44. No city dispatching, municipal telemetry or new large product module was added.

## Preserved settlement boundaries

1. Only `NOT_CLEANED` may resolve automatically from a published repeat run with final road status `COVERED`.
2. Snow banks, blocked access, slippery areas, property damage and generic problems remain open until a manager confirms the relevant evidence.
3. Every targeted repeat run requires a fresh financial preview and an exact SHA-256 fingerprint confirmation.
4. The preview exposes tariff source, billing mode, hourly and fixed components, minimum duration, rounding and night coefficient.
5. A changed tariff, resource assignment or issue version invalidates the preview and blocks session creation.
6. After the first-snowfall campaign, repeat runs default to `REAL`; a pilot `TEST` context is never inherited silently into an active product season.
7. Legacy publication cleanup preserves manually redacted text, hides ambiguous legacy photos and marks affected records for a dedicated publication review.
8. Closed issues can be republished safely without reopening their operational status.
9. Any existing `SEASON_ACTIVE` campaign blocks restarting the first-snowfall flow, with a database uniqueness guard.
10. Internal resolution comments are not used in broad resident-issue notifications.

## Release boundary

- Release identity: `44 / 0.44.0` (recovered source).
- Flyway head: `V54__pre_mvp_resident_truth_freeze.sql`.
- Source archive: `snowops_fixed_v44_recovered.zip`.
- Functional scope: settlement pilot frozen; city scope deferred.
- Recovery verification: cheap source/frontend checks only. Historical v43 runtime PASS evidence is documented in the recovery handoff but is not re-attributed to this reconstructed tree until the execution gate is rerun.
