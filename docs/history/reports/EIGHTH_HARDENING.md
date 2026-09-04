# Eighth hardening pass

## Added

- Deployment profile: `docker-compose.prod.yml`, nginx template, `.env.prod.example`.
- Database backup/restore scripts for Bash and PowerShell.
- In-memory rate limiting for login, driver GPS/control endpoints and evidence upload.
- Deployment feature flags:
  - `SNOWOPS_FEATURE_MEDIA_CAPTURE_ENABLED=false` by default;
  - `SNOWOPS_FEATURE_TEST_ROUTE_ENABLED=false` in production.
- Backend enforcement of GPS-only pilot mode when media capture is disabled.
- Per-settlement evidence retention window is now used for uploaded media expiry.
- Public history now respects settlement report retention.
- Frontend hides media controls unless `VITE_ENABLE_MEDIA_CAPTURE=true`.
- Login form no longer pre-fills demo credentials.
- Pilot runbook, sales offer and discovery questions.

## Product position after this pass

The safe default is now a GPS-only pilot: roads, weather reason, driver consent, GPS track, explicit pauses, coverage, cost calculation, review, publication and season summary. Photo/video is treated as a deliberate premium/pilot feature, not a default behavior.
