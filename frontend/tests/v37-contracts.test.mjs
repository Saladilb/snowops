import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(fileURLToPath(new URL('../..', import.meta.url)))
const read = path => readFileSync(resolve(root, path), 'utf8')

test('v37 first snowfall activation boundaries are present', () => {
  const migration = read('backend/src/main/resources/db/migration/V50__first_snowfall_activation.sql')
  const activation = read('backend/src/main/java/com/snowops/service/ActivationService.java')
  const telegram = read('backend/src/main/java/com/snowops/service/TelegramPairingService.java') + read('backend/src/main/java/com/snowops/web/ActivationController.java')
  const page = read('frontend/src/pages/FirstSnowfallPage.tsx')
  const home = read('frontend/src/pages/SettlementHomePage.tsx')
  const map = read('frontend/src/pages/AdminMapPage.tsx')
  const settlementForm = read('frontend/src/components/admin/SettlementForms.tsx')

  for (const token of ['activation_campaigns', 'telegram_pairing_tokens', 'product_mode']) assert.match(migration, new RegExp(token))
  for (const token of ['WorkSessionMode.TEST', 'ensureActiveSeason', 'FIRST_SNOWFALL']) assert.match(activation, new RegExp(token.replace('.', '\\.')))
  for (const token of ['X-Telegram-Bot-Api-Secret-Token', 'setTokenHash', 'PAIRING_TTL_SECONDS']) assert.match(telegram, new RegExp(token))
  assert.match(page, /Первый снегопад/)
  assert.match(home, /Сейчас важно/)
  assert.match(map, /Предпросмотр OSM/)
  assert.match(settlementForm, /Моё местоположение/)
})
