import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
const root = resolve(import.meta.dirname, '..', '..')
const read = path => readFileSync(resolve(root, path), 'utf8')

test('v36 transactional governance boundaries are present', () => {
  const migration = read('backend/src/main/resources/db/migration/V49__transactional_governance_and_dlq.sql')
  const recovery = read('backend/src/main/java/com/snowops/service/RecoveryStorageReplacementService.java')
    + read('backend/src/main/java/com/snowops/service/RecoveryStorageReplacementCoordinator.java')
    + read('backend/src/main/java/com/snowops/data/RecoveryPackageRepository.java')
  const notifications = read('backend/src/main/java/com/snowops/service/NotificationFanoutService.java')
    + read('backend/src/main/java/com/snowops/data/NotificationSettingsRepository.java')
    + read('backend/src/main/java/com/snowops/data/NotificationOutboxRepository.java')
  const finance = read('backend/src/main/java/com/snowops/service/FinancialDecisionService.java')
    + read('backend/src/main/java/com/snowops/service/SeasonAdjustmentService.java')
    + read('backend/src/main/java/com/snowops/data/OperationsRepository.java')
  for (const token of ['recovery_storage_replacements', 'replacement_storage_object_id', 'dead_lettered_at', 'replayed_from_id', 'approval_scope_exposure_kopecks', 'created_by_user_id']) assert.ok(migration.includes(token), token)
  for (const token of ['package -> replacement', 'getBaseContentRevision', 'activeForPackage', 'promote']) assert.ok(recovery.includes(token), token)
  for (const token of ['enabledForFanoutForShare', 'replayWithCurrentTarget', 'replay_count', "status IN ('PENDING','RETRY','SENDING')"]) assert.ok(notifications.includes(token), token)
  for (const token of ['priorOperationExposureKopecks', 'splitGuardTriggered', 'financialAdjustmentExposure', 'governedExposure']) assert.ok(finance.includes(token), token)
})
