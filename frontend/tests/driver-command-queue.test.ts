import test from 'node:test'
import assert from 'node:assert/strict'
import { createDriverCommandQueue, DRIVER_COMMAND_TTL_MS, type DriverCommandStore, type DriverLifecycleCommand } from '../src/driverCommandQueueCore.ts'

class MemoryStore implements DriverCommandStore {
  values = new Map<string, DriverLifecycleCommand>()
  async get(queueKey: string) { return this.values.get(queueKey) }
  async put(command: DriverLifecycleCommand) { this.values.set(command.queueKey, structuredClone(command)) }
  async delete(queueKey: string) { this.values.delete(queueKey) }
  async all() { return [...this.values.values()].map(value => structuredClone(value)) }
}

const base = Date.parse('2026-08-02T07:00:00Z')

test('lifecycle command is durable and retry attempts are persisted in the store', async () => {
  const store = new MemoryStore()
  const queue = createDriverCommandQueue(store, () => base)
  const command = await queue.enqueue({ queueKey: 'session-1', type: 'PAUSE', occurredAt: new Date(base).toISOString() })
  assert.equal((await queue.read('session-1'))?.type, 'PAUSE')
  const attempted = await queue.markAttempt(command)
  assert.equal(attempted.attempts, 1)
  assert.equal((await queue.read('session-1'))?.attempts, 1)
})

test('complete command cannot be downgraded to pause', async () => {
  const store = new MemoryStore()
  const queue = createDriverCommandQueue(store, () => base)
  const occurredAt = new Date(base).toISOString()
  const completed = await queue.enqueue({ queueKey: 'session-2', type: 'COMPLETE', occurredAt, comment: 'done' })
  const result = await queue.enqueue({ queueKey: 'session-2', type: 'PAUSE', occurredAt })
  assert.deepEqual(result, completed)
})

test('invalid and expired commands are pruned', async () => {
  const store = new MemoryStore()
  const queue = createDriverCommandQueue(store, () => base)
  await store.put({ queueKey: 'invalid', type: 'PAUSE', occurredAt: 'bad', createdAt: new Date(base).toISOString(), attempts: 0 })
  await store.put({ queueKey: 'old', type: 'PAUSE', occurredAt: new Date(base - DRIVER_COMMAND_TTL_MS - 1).toISOString(), createdAt: new Date(base - DRIVER_COMMAND_TTL_MS - 1).toISOString(), attempts: 0 })
  assert.equal(await queue.read('invalid'), null)
  assert.equal(await queue.prune(), 1)
  assert.equal(await queue.read('old'), null)
})
