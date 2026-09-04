import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'

const read = path => readFileSync(new URL(path, import.meta.url), 'utf8')
const migration = read('../../backend/src/main/resources/db/migration/V51__resident_issues_and_public_profiles.sql')
const service = read('../../backend/src/main/java/com/snowops/service/ResidentIssueService.java') + read('../../backend/src/main/java/com/snowops/service/ResidentRepeatRunService.java') + read('../../backend/src/main/java/com/snowops/service/ResidentIssueLifecycleService.java')
const repository = read('../../backend/src/main/java/com/snowops/data/ResidentIssueRepository.java')
const publicService = read('../../backend/src/main/java/com/snowops/service/PublicViewService.java') + read('../../backend/src/main/java/com/snowops/service/PublicRoadPresentationService.java')
const publicController = read('../../backend/src/main/java/com/snowops/web/PublicController.java')
const publicPage = read('../src/pages/PublicPage.tsx')
const issuePage = read('../src/pages/ResidentIssuesPage.tsx')
const settlementForms = read('../src/components/admin/SettlementForms.tsx')
const activation = read('../src/pages/FirstSnowfallPage.tsx')
const contractor = read('../src/pages/ContractorPage.tsx')
const dashboard = read('../src/pages/AdminDashboard.tsx')

test('v39 gives resident issues a moderated, deduplicated lifecycle and repeat run', () => {
  for (const token of ['resident_issues', 'support_count', 'repeat_session_id', 'public_visibility_profile']) assert.ok(migration.includes(token), token)
  for (const token of ['duplicateForUpdate', 'RESIDENT_REPEAT_RUN_CREATED', 'createRepeatRun', 'onPublished']) assert.ok(service.includes(token), token)
  assert.ok(repository.includes('PUBLIC_VISIBLE'))
  assert.ok(!repository.match(/PUBLIC_VISIBLE[\s\S]{0,120}ResidentIssueStatus\.NEW/))
  for (const token of ['Назначить целевой выезд', 'Отметить устранённым', 'issue.supportCount']) assert.ok(issuePage.includes(token), token)
})

test('v39 public page is short by default, profile controlled and does not claim 0 of 0 success', () => {
  for (const token of ['STATUS_ONLY', 'STATUS_EVIDENCE', 'STATUS_FINANCE', 'FULL']) assert.ok(migration.includes(token), token)
  for (const token of ['publicCompactDefault', 'publicVisibilityProfile', 'Что показывать жителям']) assert.ok(settlementForms.includes(token), token)
  for (const token of ['Зимний план ещё не настроен', 'totalInScope == 0', 'PublicRoadSummary']) assert.ok(publicService.includes(token), token)
  for (const token of ['Показать подробности выезда', 'Не указывайте телефон', 'Проверить своё обращение', 'зафиксирован проход']) assert.ok(publicPage.includes(token), token)
  assert.ok(publicController.includes('CacheControl.maxAge'))
})

test('v39 closes non-city commercial gaps without pretending to be a municipal dispatcher', () => {
  for (const token of ['seasonOfferRub', 'Оплата сейчас не списывается', 'Запросить продолжение']) assert.ok(activation.includes(token), token)
  for (const token of ['Ожидают решения', 'Финансово одобрено', 'Выгода подрядчика']) assert.ok(contractor.includes(token), token)
  for (const token of ['Сводка нескольких территорий', 'portfolioRoads', 'Страницы жителей']) assert.ok(dashboard.includes(token), token)
  assert.ok(!dashboard.includes('городская диспетчерская'))
})
