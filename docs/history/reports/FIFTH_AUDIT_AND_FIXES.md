# Fifth audit and fixes

## Scope

This pass targeted pilot quality rather than feature breadth. The focus was whether SnowOps can be trusted as a money/history product when a driver pauses, loses connection, uploads buffered GPS, or when the admin manually adjusts road coverage.

## Fixed

### 1. Pause intervals are now first-class data

Before this pass, `paused_seconds` excluded pause time from the billable duration, but the system did not preserve the actual pause intervals. That meant GPS collected during a pause could still influence coverage and active movement.

Added `work_session_pauses` with `started_at` / `ended_at`. Pause start opens an interval; resume/complete/cancel closes it.

### 2. Pause-time GPS no longer proves work

Coverage queries now exclude GPS points whose timestamps fall into explicit pause intervals. Latest active road detection also ignores pause-time points.

### 3. Pause-time evidence is rejected

Photo/video evidence captured inside an explicit pause is now rejected as proof of work.

### 4. Active movement excludes pause-time points

The cost calculation service filters GPS points against persisted pause intervals before computing active movement.

### 5. Manual coverage override is explicit

Manual corrections now use `manual_override = true`. Recalculation preserves only explicit manual decisions, not any row with a non-empty note.

### 6. Public season summary

The public page now includes season-level money transparency: number of published trips, billable minutes, total calculated amount, total approved amount and per-home total when homes count is configured.

### 7. Audit actors are more useful

Admin work-session actions now write the authenticated username into the audit log rather than hardcoding `admin`.

### 8. Invalid buffered media no longer blocks the driver queue

The browser driver page now drops permanently rejected media from the offline queue (for example evidence captured during pause, stale link, oversized or unsupported file). Transient failures still remain queued for retry.

### 9. QA script covers pause-time GPS and media

The hard QA script now asserts that GPS and media captured during an explicit pause are not accepted as work proof, while valid pre-pause offline GPS can still be uploaded later.

## Still not solved

- Real RBAC / organization scoping is still not implemented.
- Frontend lockfile still needs a successful local package install.
- Weather API is not integrated yet.
- Map matching remains MVP-level; it proves likely passage, not snow quality.
- Production deployment requires HTTPS, real secrets, backups and retention policy.
