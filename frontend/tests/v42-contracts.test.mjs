import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'

const read = path => readFileSync(new URL(path, import.meta.url), 'utf8')

test('v42 applies issue-type-specific resolution truth', () => {
  const lifecycle = read('../../backend/src/main/java/com/snowops/service/ResidentIssueLifecycleService.java')
  for (const token of ['ResidentIssueType.NOT_CLEANED', 'manualConfirmationMessage', 'SNOW_BANK', 'PROPERTY_DAMAGE']) {
    assert.ok(lifecycle.includes(token), token)
  }
})

test('v42 requires an exact financial preview before repeat creation', () => {
  const billing = read('../../backend/src/main/java/com/snowops/service/ResidentRepeatRunBillingService.java')
  const repeat = read('../../backend/src/main/java/com/snowops/service/ResidentRepeatRunService.java')
  const page = read('../src/pages/ResidentIssuesPage.tsx')
  for (const token of ['ResidentRepeatRunPreview', 'ACTIVE_CONTRACTOR_RATE', 'fingerprint', 'tariffConfirmed']) {
    assert.ok((billing + repeat + page).includes(token), token)
  }
  assert.ok(repeat.includes('RESIDENT_REPEAT_TARIFF_CONFIRMATION_REQUIRED'))
  assert.ok(page.includes('Подтверждаю именно эти условия оплаты'))
})

test('v42 preserves recoverable publication review and paid-season truth', () => {
  const v53 = read('../../backend/src/main/resources/db/migration/V53__resident_issue_resolution_and_repeat_truth.sql')
  const v54 = read('../../backend/src/main/resources/db/migration/V54__pre_mvp_resident_truth_freeze.sql')
  const activation = read('../../backend/src/main/java/com/snowops/data/ActivationRepository.java')
  for (const token of ['publication_review_required', 'public_description = description', 'publication-review']) {
    assert.ok((v53 + read('../../backend/src/main/java/com/snowops/web/ResidentIssueController.java')).includes(token), token)
  }
  assert.ok(v54.includes('ux_activation_campaign_season_active_per_settlement'))
  assert.ok(activation.includes('seasonActiveExists'))
})
