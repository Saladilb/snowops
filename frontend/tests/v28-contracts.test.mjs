import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import test from 'node:test'
import { fileURLToPath } from 'node:url'

const frontendRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const projectRoot = path.resolve(frontendRoot, '..')
const read = relative => fs.readFileSync(path.join(projectRoot, relative), 'utf8')

test('critical work-session and report commands replay through server idempotency receipts', () => {
  const controller = read('backend/src/main/java/com/snowops/web/WorkSessionController.java')
  const idempotency = read('backend/src/main/java/com/snowops/service/IdempotencyService.java')

  for (const operation of [
    'work-session:start:',
    'work-session:pause:',
    'work-session:complete:',
    'work-session:cancel:',
    'work-session:driver-link:rotate:',
    'work-session:driver-link:revoke:',
    'work-session:recalculate:',
    'work-session:publish:',
    'work-session:report:correct:',
    'work-session:report:revoke:',
    'work-session:coverage:override:'
  ]) {
    assert.match(controller, new RegExp(operation.replaceAll(':', '\\:')))
  }
  assert.match(controller, /@RequestHeader\(name = "Idempotency-Key", required = false\)/)
  assert.match(controller, /idempotency\.executeVoid\(/)
  assert.match(idempotency, /public void executeVoid\(/)
  assert.match(idempotency, /return Boolean\.TRUE/)
})

test('operation weather is bound under a write lock before a session is persisted', () => {
  const service = read('backend/src/main/java/com/snowops/service/WorkSessionCreationService.java')

  assert.match(service, /requireOperationForUpdate\(request\.operationId\(\)\)/)
  assert.doesNotMatch(service, /requireOperation\(request\.operationId\(\)\)/)
  assert.match(service, /operation\.getWeatherEvent\(\) == null && weather != null/)
  assert.match(service, /operation\.setWeatherEvent\(weather\)/)
  assert.match(service, /operation\.setWeatherEvent\(weather\)[\s\S]*operations\.flush\(\)/)
  assert.match(service, /operation = resolveOperation\(operation, settlement, weather, request, username\)[\s\S]*session\.setWeatherEvent\(weather\)/)
  assert.match(service, /session\.setWeatherEvent\(weather\)/)
})

test('database rejects cross-settlement or split-weather operation aggregates', () => {
  const migration = read('backend/src/main/resources/db/migration/V43__operation_weather_and_command_integrity.sql')

  for (const contract of [
    'trg_work_operation_weather_scope',
    'trg_work_operation_weather_inheritance',
    'trg_work_session_operation_scope',
    'Work operation weather must belong to the same settlement',
    'Bound work operation weather is immutable after session creation',
    'Work session weather must match the operation weather',
    "status <> 'PUBLISHED'",
    'UPDATE work_operations o'
  ]) {
    assert.match(migration, new RegExp(contract.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')))
  }
})
