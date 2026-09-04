# Third audit and fixes

This pass focused on SnowOps business logic and MVP reliability rather than cosmetic issues.

## Fixed

1. Pause accounting is now explicit. `PAUSED` intervals are stored on the work session and excluded from calculated billable elapsed time. This prevents a stopped/paused tractor from inflating the public cost story.
2. Vehicle listing no longer shows vehicles assigned to another settlement just because they belong to the same organization through a contractor. Shared organization-level vehicles still work when `settlement_id` is null.
3. GPS upload no longer lets one stale or clock-skewed buffered point poison the whole offline batch. Invalid timestamps are skipped; valid points are still accepted.
4. Driver UI copy now says pause time is not counted, so the field behavior matches the cost model.

## Still not fully solved

- Driver links are signed but not expiring/revocable yet.
- Coverage is still approximate GPS pass evidence, not a quality-of-cleaning verdict.
- Full local Maven/Docker validation must be run outside this environment.
- Multi-tenant production authorization is still demo-grade.
