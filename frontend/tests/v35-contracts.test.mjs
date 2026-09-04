import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
const root = resolve(import.meta.dirname, '..', '..')
const read = path => readFileSync(resolve(root, path), 'utf8')

test('v35 UX safety, governance and lifecycle finish boundaries are present', () => {
  const migration = read('backend/src/main/resources/db/migration/V48__ux_governance_and_lifecycle_finish.sql')
  const recovery = read('frontend/src/driverRecovery.ts') + read('frontend/src/gpsQueue.ts') + read('frontend/src/hooks/useDriverTerminalRecovery.ts')
  const recoveryBackend = read('backend/src/main/java/com/snowops/service/RecoveryPackageService.java') + read('backend/src/main/java/com/snowops/service/RecoveryPackageInspector.java') + read('backend/src/main/java/com/snowops/service/RecoveryStorageReplacementService.java') + read('backend/src/main/java/com/snowops/service/RecoveryStorageReplacementCoordinator.java')
  const adjustments = read('backend/src/main/java/com/snowops/service/SeasonAdjustmentService.java') + read('backend/src/main/java/com/snowops/model/SeasonAdjustment.java')
  const notifications = read('backend/src/main/java/com/snowops/service/NotificationRetentionService.java') + read('backend/src/main/java/com/snowops/data/NotificationSettingsRepository.java')
  for (const token of ['close_homes_count', 'PENDING_APPROVAL', 'public_explanation', 'review_due_at', 'hard_expire_at', 'storage_repair_count']) assert.ok(migration.includes(token), token)
  for (const token of ['SNOWOPS-RECOVERY-V5', 'exportGpsJsonl', 'FILE_SYSTEM_CONFIRMED', 'USER_CONFIRMED_DOWNLOAD']) assert.ok(recovery.includes(token), token)
  for (const token of ['requestDeleteObject', 'RECOVERY_STORAGE_REPAIRED', 'ENVELOPE_V5', 'verifyGpsJsonl']) assert.ok(recoveryBackend.includes(token), token)
  for (const token of ['second-approval-threshold-rub', 'SEASON_ADJUSTMENT_SELF_APPROVAL_FORBIDDEN', 'publicExplanation']) assert.ok(adjustments.includes(token), token)
  for (const token of ['failed-metadata-retention-days', 'purgeRedactedFailedBefore', 'deliveryCounts']) assert.ok(notifications.includes(token), token)
})
