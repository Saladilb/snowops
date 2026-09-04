# Fourth audit and fixes — pilot hardening pass

This pass closes the remaining MVP risks that were still product-critical after v3.

## Fixed

1. **Driver links are no longer effectively immortal.**
   - Driver links are now versioned, signed, expiring tokens.
   - Work sessions store `driver_token_issued_at`, `driver_token_expires_at`, `driver_token_revoked_at`, and `driver_token_version`.
   - Rotating a link invalidates all older links.
   - Revoking a link blocks driver access immediately.
   - Default TTL: 168 hours (`SNOWOPS_DRIVER_LINK_TTL_HOURS`).

2. **Added decision/audit log.**
   - New `audit_events` table and `AuditEvent` model.
   - Important operations are now recorded: session created/started/paused/resumed/completed/cancelled/recalculated/reviewed/published, coverage overrides, driver-link rotation/revocation, GeoJSON road import.
   - Work session details expose `auditEvents` so the admin can see the money/decision history.

3. **Cost rules are less naive.**
   - Added billing modes:
     - `HOURLY` — hourly rate only.
     - `FIXED` — fixed fee for the whole departure.
     - `HOURLY_WITH_FIXED_FEE` — base fixed fee plus hourly component.
   - Added `fixed_fee_kopecks` and `rounding_minutes` snapshots on both session and cost calculation.
   - Billing rules are stored on the session, so future contractor-rate changes do not rewrite old history.
   - Cost calculator now supports minute rounding upward.

4. **Admin can manage driver-link risk.**
   - Added endpoints:
     - `POST /api/work-sessions/{id}/driver-link/rotate`
     - `POST /api/work-sessions/{id}/driver-link/revoke`
   - Session UI now has actions to rotate/revoke the driver link.

5. **GeoJSON road import.**
   - Added endpoint: `POST /api/settlements/{settlementId}/road-segments/import/geojson`.
   - Supports GeoJSON `FeatureCollection` with `LineString` and `MultiLineString` geometries.
   - Imported roads are created as active residential roads with a review note.
   - Admin map UI now has a simple GeoJSON file import button.

6. **Token validation now protects media/GPS too.**
   - GPS uploads and evidence uploads validate the current driver token against DB state, expiry, version and revocation.

## Still intentionally not done

1. Full multi-user RBAC is not implemented. The app still uses the demo admin model.
2. Weather API integration is still pending. Weather events remain manual.
3. Production deployment hardening still needs real secrets, HTTPS, domain, backups and environment separation.
4. Frontend lockfile could not be generated in this environment because `npm install --package-lock-only` timed out. Generate it locally and commit it before production use.
5. Map matching is still MVP-grade. It shows probable vehicle passage, not legally guaranteed cleaning quality.

## Required local validation

```powershell
cd backend
mvn test
```

```powershell
cd frontend
npm install
npm run build
```

```powershell
docker compose up --build
```

Then run the manual happy path:

1. Create settlement.
2. Import or draw roads.
3. Create weather event.
4. Create work session with desired billing mode.
5. Copy driver link.
6. Start from driver page.
7. Upload GPS / simulate test route.
8. Pause/resume and ensure paused time is excluded.
9. Complete session.
10. Override one road coverage.
11. Review and approve amount.
12. Publish report.
13. Check public page.
14. Rotate driver link and verify old link fails.
15. Revoke driver link and verify driver page is blocked.
