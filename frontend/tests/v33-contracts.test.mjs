import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
const root = resolve(import.meta.dirname, '..', '..')
const read = path => readFileSync(resolve(root, path), 'utf8')

test('v33 season, notification and recovery boundaries are present', () => {
  const migration = read('backend/src/main/resources/db/migration/V46__season_integrity_notification_isolation_and_recovery_storage.sql')
  const notifications = read('backend/src/main/java/com/snowops/service/NotificationFanoutService.java')
    + read('backend/src/main/java/com/snowops/service/NotificationSettingsService.java')
  const recovery = read('backend/src/main/java/com/snowops/service/RecoveryPackageService.java')
  const inspector = read('backend/src/main/java/com/snowops/service/RecoveryPackageInspector.java')
  const readiness = read('frontend/src/pages/OperationalReadinessPage.tsx') + read('frontend/src/components/readiness/NotificationManagementPanel.tsx') + read('frontend/src/components/readiness/RecoveryManagementPanel.tsx')
  for (const token of ['ALTER COLUMN season_budget_id SET NOT NULL', 'ex_season_budget_no_overlap', 'chk_closed_season_snapshot', 'notification_events', 'storage_object_id']) assert.ok(migration.includes(token), token)
  for (const token of ['enqueueFailedTarget', 'requireAllowedWebhook', 'NotificationFanoutService']) assert.ok(notifications.includes(token), token)
  for (const token of ['DRIVER_SESSION_SIGNED', 'setContentExpiresAt', 'storage.stage']) assert.ok(recovery.includes(token), token)
  for (const token of ['JsonParser', 'snowops-driver-recovery-v3', 'payloadHmacSha256']) assert.ok(inspector.includes(token), token)
  for (const token of ['canManageSettlement', "api<AuthUser>('/api/auth/me')", 'minLength={32}', 'подписан секретом сессии']) assert.ok(readiness.includes(token), token)
})
