import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import test from 'node:test'
import { fileURLToPath } from 'node:url'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const read = relative => fs.readFileSync(path.join(root, relative), 'utf8')

 test('map uses direct Leaflet with a replaceable policy-compliant tile provider', () => {
  const manifest = JSON.parse(read('package.json'))
  const map = read('src/components/MapView.tsx')
  const nginx = read('nginx/default.conf')

  assert.equal(manifest.dependencies['react-leaflet'], undefined)
  assert.match(map, /L\.map\(/)
  assert.match(map, /L\.tileLayer\(/)
  assert.match(map, /VITE_TILE_URL/)
  assert.match(map, /VITE_TILE_ATTRIBUTION/)
  assert.match(map, /https:\/\/tile\.openstreetmap\.org\/\{z\}\/\{x\}\/\{y\}\.png/)
  assert.doesNotMatch(map, /\{s\}\.tile\.openstreetmap\.org/)
  assert.match(map, /openstreetmap\.org\/copyright/)
  assert.match(map, /bubblingMouseEvents: false/)
  assert.match(nginx, /Referrer-Policy strict-origin-when-cross-origin/)
  assert.doesNotMatch(nginx, /Referrer-Policy no-referrer/)
  assert.match(nginx, /__SNOWOPS_TILE_CSP_SOURCE__/)
})

 test('session mode is explicit in the UI and independent from free-text reason', () => {
  const types = read('src/types/common.ts')
  const form = read('src/components/admin/SessionForm.tsx')
  const driver = read('src/pages/DriverPage.tsx')
  const dashboard = read('src/pages/AdminDashboard.tsx')

  assert.match(types, /type SessionMode = 'REAL' \| 'TEST'/)
  assert.match(form, /sessionMode/)
  assert.match(form, /<option value="REAL">Рабочий<\/option>/)
  assert.match(form, /<option value="TEST">Тестовый<\/option>/)
  assert.match(driver, /session\.sessionMode === 'TEST'/)
  assert.match(dashboard, /session\.sessionMode === 'TEST'/)
  for (const source of [form, driver, dashboard]) {
    assert.doesNotMatch(source, /reason\.(startsWith|includes)\([^)]*TEST/)
  }
})
