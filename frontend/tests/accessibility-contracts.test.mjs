import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'

const driverPage = readFileSync(new URL('../src/pages/DriverPage.tsx', import.meta.url), 'utf8')
const gps = readFileSync(new URL('../src/components/DriverGpsStatus.tsx', import.meta.url), 'utf8')
const media = readFileSync(new URL('../src/components/DriverMediaStatus.tsx', import.meta.url), 'utf8')
const pending = readFileSync(new URL('../src/components/DriverPendingCommandPanel.tsx', import.meta.url), 'utf8')
const readiness = readFileSync(new URL('../src/components/DriverDeviceReadiness.tsx', import.meta.url), 'utf8')
const sync = readFileSync(new URL('../src/components/DriverSyncStatus.tsx', import.meta.url), 'utf8')
const browserE2e = readFileSync(new URL('../e2e/pilot.cdp.mjs', import.meta.url), 'utf8')


test('driver live state is announced to assistive technologies', () => {
  for (const source of [gps, media, pending]) {
    assert.match(source, /role="status"/)
    assert.match(source, /aria-live="polite"/)
  }
  assert.match(sync, /aria-label="Состояние синхронизации"/)
})

test('driver blocking warnings and failures use alert semantics', () => {
  assert.match(readiness, /driver-preflight alert alert-error/)
  assert.match(readiness, /driver-preflight alert alert-warning/)
  assert.match(readiness, /role="alert"/)
  assert.match(driverPage, /alert alert-warning" role="alert"/)
  assert.match(driverPage, /className="alert" role="alert"/)
})

test('browser gate audits names and the real offline driver lifecycle', () => {
  assert.match(browserE2e, /assertAccessibleControls/)
  assert.match(browserE2e, /Browser\.setPermission/)
  assert.match(browserE2e, /Network\.emulateNetworkConditions/)
  assert.match(browserE2e, /offline durable completion/)
  assert.match(browserE2e, /driver cookie reload/)
})
