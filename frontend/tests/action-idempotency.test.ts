import test from 'node:test'
import assert from 'node:assert/strict'
import { beginAdminAction, completeAdminAction, failAdminAction } from '../src/actionIdempotency.ts'

test('same unfinished admin action reuses its idempotency key', async () => {
  const first = await beginAdminAction('POST', '/api/work-sessions', '{"settlementId":"one"}')
  const second = await beginAdminAction('POST', '/api/work-sessions', '{"settlementId":"one"}')
  assert.ok(first)
  assert.equal(second?.idempotencyKey, first?.idempotencyKey)
  completeAdminAction(first)
  const third = await beginAdminAction('POST', '/api/work-sessions', '{"settlementId":"one"}')
  assert.notEqual(third?.idempotencyKey, first?.idempotencyKey)
  completeAdminAction(third)
})

test('retryable failures retain the action key and validation failures release it', async () => {
  const pending = await beginAdminAction('POST', '/api/operations', '{"reason":"snow"}')
  failAdminAction(pending, 503)
  assert.equal((await beginAdminAction('POST', '/api/operations', '{"reason":"snow"}'))?.idempotencyKey, pending?.idempotencyKey)
  failAdminAction(pending, 400, 'VALIDATION_FAILED')
  assert.notEqual((await beginAdminAction('POST', '/api/operations', '{"reason":"snow"}'))?.idempotencyKey, pending?.idempotencyKey)
})


test('server idempotency retry codes retain the original action key', async () => {
  for (const code of ['IDEMPOTENCY_REQUEST_IN_PROGRESS', 'IDEMPOTENCY_RETRY_REQUIRED', 'IDEMPOTENCY_RECEIPT_LOST']) {
    const body = JSON.stringify({ code })
    const pending = await beginAdminAction('POST', '/api/work-sessions', body)
    failAdminAction(pending, 409, code)
    assert.equal((await beginAdminAction('POST', '/api/work-sessions', body))?.idempotencyKey, pending?.idempotencyKey)
    completeAdminAction(pending)
  }
})

test('driver and authentication calls never receive admin idempotency keys', async () => {
  assert.equal(await beginAdminAction('POST', '/api/driver/session/gps', '{}'), null)
  assert.equal(await beginAdminAction('POST', '/api/auth/login', '{}'), null)
})
