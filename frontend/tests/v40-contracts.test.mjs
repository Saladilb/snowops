import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'

const read = path => fs.readFileSync(new URL(path, import.meta.url), 'utf8')

test('v40 separates private resident content from moderated public content', () => {
  const issue = read('../../backend/src/main/java/com/snowops/model/ResidentIssue.java')
  const service = read('../../backend/src/main/java/com/snowops/service/ResidentIssueService.java')
  assert.match(issue, /publicDescription/)
  assert.match(issue, /publicPhotoVisible/)
  assert.match(service, /RESIDENT_ISSUE_PUBLIC_TEXT_REQUIRED/)
  assert.match(service, /ResidentIssueIntakeMode/)
})

test('v40 binds issues to relevant road scope and uses event driven lifecycle', () => {
  const repo = read('../../backend/src/main/java/com/snowops/data/ResidentIssueRepository.java')
  const lifecycle = read('../../backend/src/main/java/com/snowops/service/ResidentIssueLifecycleService.java')
  assert.match(repo, /latestRelevantSession/)
  assert.match(repo, /WorkSessionRoadScope/)
  assert.match(lifecycle, /onStarted/)
  assert.match(lifecycle, /onCancelled/)
  assert.match(lifecycle, /onPublished/)
})

test('v40 separates interest, contract and active season truth', () => {
  const service = read('../../backend/src/main/java/com/snowops/service/ActivationService.java')
  const contractor = read('../src/pages/ContractorPage.tsx')
  assert.match(service, /markCommercialReview/)
  assert.match(service, /markContracted/)
  assert.match(service, /activateSeason/)
  assert.match(contractor, /financialStatus/)
  assert.match(contractor, /resultPublished/)
})
