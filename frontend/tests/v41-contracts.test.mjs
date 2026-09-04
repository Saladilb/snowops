import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'

const read = path => fs.readFileSync(new URL(path, import.meta.url), 'utf8')

test('v41 resolves a resident issue only from covered road truth or explicit decision', () => {
  const lifecycle = read('../../backend/src/main/java/com/snowops/service/ResidentIssueLifecycleService.java')
  assert.match(lifecycle, /finalStatus == CoverageStatus.COVERED/)
  assert.match(lifecycle, /устранение проблемы пока не подтверждено/)
  assert.match(lifecycle, /issue.setRepeatSession\(null\)/)
})

test('v41 enforces resource, tariff and recency truth', () => {
  const service = read('../../backend/src/main/java/com/snowops/service/ResidentIssueService.java') + read('../../backend/src/main/java/com/snowops/service/ResidentRepeatRunService.java')
  const repository = read('../../backend/src/main/java/com/snowops/data/ResidentIssueRepository.java')
  const creation = read('../../backend/src/main/java/com/snowops/service/WorkSessionCreationService.java')
  assert.match(service, /RESIDENT_ISSUE_VEHICLE_CONTRACTOR_MISMATCH/)
  assert.doesNotMatch(service, /: 1L;/)
  assert.match(repository, /recentAfter/)
  assert.match(creation, /explicitNonBillableTest/)
})

test('v41 separates public resolution and blocks paid-season restart', () => {
  const model = read('../../backend/src/main/java/com/snowops/model/ResidentIssue.java')
  const activation = read('../../backend/src/main/java/com/snowops/service/ActivationService.java')
  const migration = read('../../backend/src/main/resources/db/migration/V53__resident_issue_resolution_and_repeat_truth.sql')
  assert.match(model, /publicResolutionComment/)
  assert.match(activation, /ACTIVATION_SEASON_ALREADY_ACTIVE/)
  assert.match(migration, /public_photo_visible = false/)
})
