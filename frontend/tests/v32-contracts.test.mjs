import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
const root = resolve(import.meta.dirname, '..', '..')
const read = path => readFileSync(resolve(root, path), 'utf8')

test('v32 operational completeness boundaries are present', () => {
  const migration = read('backend/src/main/resources/db/migration/V45__operational_completeness.sql')
  const recovery = read('backend/src/main/java/com/snowops/service/RecoveryPackageService.java') + read('backend/src/main/java/com/snowops/service/RecoveryPackageInspector.java') + read('backend/src/main/java/com/snowops/model/RecoveryPackage.java')
  const notifications = read('backend/src/main/java/com/snowops/service/NotificationSettingsService.java') + read('backend/src/main/java/com/snowops/model/SettlementNotificationTarget.java')
  const onboarding = read('backend/src/main/java/com/snowops/service/OnboardingService.java') + read('backend/src/main/java/com/snowops/web/OperationalApiModels.java')
  const frontend = read('frontend/src/pages/OperationalReadinessPage.tsx') + read('frontend/src/components/readiness/RecoveryManagementPanel.tsx')
  for (const token of ['recovery_packages', 'settlement_notification_targets', 'total_material_amount_kopecks', 'uk_season_budget_one_active']) assert.ok(migration.includes(token), token)
  for (const token of ['RECOVERY_DIGEST_MISMATCH', 'RECOVERY_SESSION_MISMATCH', 'payloadCiphertext']) assert.ok(recovery.includes(token), token)
  for (const token of ['destinationFingerprint', 'eventCategories', 'SensitiveDataCipher']) assert.ok(notifications.includes(token), token)
  assert.ok(onboarding.includes('readyForRealOperation'))
  assert.ok(frontend.includes('Recovery intake'))
})
