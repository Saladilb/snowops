import test from 'node:test'
import assert from 'node:assert/strict'
import { canonicalGpsPayload, createGpsBatchId, gpsPayloadSha256, verifyGpsBatchReceipt } from '../src/gpsBatchCore.ts'

const points = [{
  recordedAt: '2026-08-02T08:00:00.123Z', lat: 55.7315, lon: 48.812, accuracyM: 6,
  speedMps: 1, source: 'BROWSER',
}]

test('GPS payload digest is deterministic and sensitive to coordinates', async () => {
  assert.equal(canonicalGpsPayload(points), canonicalGpsPayload(structuredClone(points)))
  assert.equal(await gpsPayloadSha256(points), await gpsPayloadSha256(structuredClone(points)))
  assert.notEqual(await gpsPayloadSha256(points), await gpsPayloadSha256([{ ...points[0], lon: 48.813 }]))
})

test('GPS batch identifiers are RFC 4122 version 4 UUIDs', () => {
  assert.match(createGpsBatchId(), /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
})

test('GPS points are removed only after an exact server receipt', () => {
  const receipt = {
    total: 1, accepted: 1, suspicious: 0, rejected: 0, coverageRecalculationQueued: true,
    reasons: [], receiptId: createGpsBatchId(), clientBatchId: createGpsBatchId(), payloadSha256: 'a'.repeat(64), duplicate: false,
  }
  assert.equal(verifyGpsBatchReceipt(receipt, receipt.clientBatchId, receipt.payloadSha256, 1), true)
  assert.equal(verifyGpsBatchReceipt({ ...receipt, payloadSha256: 'b'.repeat(64) }, receipt.clientBatchId, receipt.payloadSha256, 1), false)
  assert.equal(verifyGpsBatchReceipt({ ...receipt, total: 2 }, receipt.clientBatchId, receipt.payloadSha256, 1), false)
})


test('canonical GPS payload expands exponent notation like the server decimal form', () => {
  const canonical = canonicalGpsPayload([{ recordedAt: '2026-08-02T00:00:00Z', lat: 1e-7, lon: -1.2e-7 }])
  assert.match(canonical, /0\.0000001/)
  assert.match(canonical, /-0\.00000012/)
  assert.doesNotMatch(canonical, /e-/i)
})


test('canonical GPS timestamp matches Java Instant.toString at exact seconds', () => {
  const canonical = canonicalGpsPayload([{ recordedAt: '2026-01-10T10:00:00.000Z', lat: 55, lon: 49 }])
  assert.equal(canonical.split('\u001f')[0], '2026-01-10T10:00:00Z')
})
