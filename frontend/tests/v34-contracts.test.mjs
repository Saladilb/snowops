import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
const root = resolve(import.meta.dirname, '..', '..')
const read = path => readFileSync(resolve(root, path), 'utf8')

test('v34 closed-season, recovery and notification lifecycle boundaries are present', () => {
  const migration = read('backend/src/main/resources/db/migration/V47__closed_season_consistency_recovery_and_notification_lifecycle.sql')
  const aggregate = read('backend/src/main/java/com/snowops/service/SeasonAggregateService.java')
  const recovery = read('frontend/src/driverRecovery.ts') + read('frontend/src/incrementalSha256.ts') + read('backend/src/main/java/com/snowops/service/RecoveryPackageInspector.java')
  const inspector = read('backend/src/main/java/com/snowops/service/RecoveryPackageInspector.java')
  const notifications = read('backend/src/main/java/com/snowops/data/NotificationOutboxRepository.java')
    + read('backend/src/main/java/com/snowops/service/NotificationRetentionService.java')
  for (const token of ['season_adjustments', 'snowops_lock_mutable_season', 'content_revision', 'send_started_at', "status IN ('PENDING','RETRY','SENDING')"]) assert.ok(migration.includes(token), token)
  for (const token of ['operation.season_budget_id = :seasonBudgetId', 'adjustmentTotalKopecks', 'closedSnapshot']) assert.ok(aggregate.includes(token), token)
  for (const token of ['SNOWOPS-RECOVERY-V4', 'SNOWOPS-RECOVERY-V5', 'sha256BlobIncrementally', 'item.blob', 'payloadHmacSha256']) assert.ok(recovery.includes(token), token)
  for (const token of ['MAX_MEDIA_ITEMS', 'safeHeaderValue', 'verifyBundleMedia', 'RECOVERY_GPS_TOO_MANY']) assert.ok(inspector.includes(token), token)
  for (const token of ["status = 'SENDING'", 'payload_redacted_at', 'purgeTerminalBefore', 'redactFailedBefore']) assert.ok(notifications.includes(token), token)
})
