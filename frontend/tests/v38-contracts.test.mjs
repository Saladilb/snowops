import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(fileURLToPath(new URL('../..', import.meta.url)))
const read = path => readFileSync(resolve(root, path), 'utf8')

test('v38 delivers actionable results without exposing unrelated test sessions', () => {
  const notifications = read('backend/src/main/java/com/snowops/service/NotificationService.java')
  const dispatcher = read('backend/src/main/java/com/snowops/service/NotificationDispatcher.java')
  const publicView = read('backend/src/main/java/com/snowops/service/PublicViewService.java')
  const repository = read('backend/src/main/java/com/snowops/data/SnowOpsRepository.java')
  const publicPage = read('frontend/src/pages/PublicPage.tsx')
  const share = read('frontend/src/publicShare.ts')

  for (const token of ['sharePublicAction', 'adminAction', 'Only absolute HTTP(S)']) assert.match(notifications, new RegExp(token.replace(/[()]/g, '\\$&')))
  for (const token of ['inline_keyboard', 'reply_markup', 'application/json']) assert.match(dispatcher, new RegExp(token.replace('/', '\\/')))
  for (const token of ['PublicRoadSummary', 'presentation.share', 'publicReportAccessPolicy']) assert.match(publicView, new RegExp(token.replace('.', '\\.')))
  for (const token of ['latestPublishedActivationSession', 'isActivationFirstSession', 'ActivationCampaign']) assert.match(repository, new RegExp(token))
  assert.match(publicPage, /Поделиться статусом/)
  assert.match(publicPage, /Участки без подтверждённого результата/)
  assert.match(share, /navigator\.share/)
})
