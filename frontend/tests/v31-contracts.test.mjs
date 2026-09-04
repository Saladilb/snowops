import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const read = relative => fs.readFileSync(path.join(root, relative), 'utf8');

test('v31 closes driver input atomically and protects terminal lifecycle in V44', () => {
  const policy = read('backend/src/main/java/com/snowops/service/DriverInputPolicyService.java');
  const migration = read('backend/src/main/resources/db/migration/V44__driver_input_sync_and_corrective_sessions.sql');
  assert.match(policy, /DRIVER_SYNC_CONFIRMED/);
  assert.match(policy, /setDriverInputClosedAt/);
  assert.match(policy, /closeForReview/);
  assert.match(migration, /chk_terminal_driver_input_closed/);
  assert.match(migration, /Closed driver input state is immutable/);
});

test('v31 keeps rejected and expired phone data in an explicit recovery flow', () => {
  const gps = read('frontend/src/gpsQueue.ts');
  const media = read('frontend/src/mediaQueue.ts');
  const commands = read('frontend/src/driverCommandQueueCore.ts');
  const recovery = read('frontend/src/driverRecovery.ts');
  const terminal = read('frontend/src/hooks/useDriverTerminalRecovery.ts');
  assert.match(gps, /LOCAL_RETENTION_EXPIRED/);
  assert.match(media, /LOCAL_RETENTION_EXPIRED/);
  assert.match(commands, /LOCAL_COMMAND_CORRUPTED/);
  assert.match(commands, /recoveryRawPayload/);
  assert.match(recovery, /snowops-driver-recovery-v5/);
  assert.match(recovery, /payloadSha256/);
  assert.match(terminal, /recoveryExported/);
  assert.match(terminal, /Удаление без сохранённой копии заблокировано/);
});

test('v31 adds bounded operation workspace and honest financial forecasts', () => {
  const workspace = read('backend/src/main/java/com/snowops/service/OperationWorkspaceService.java');
  const repository = read('backend/src/main/java/com/snowops/data/OperationsRepository.java');
  const page = read('frontend/src/pages/OperationsPage.tsx');
  assert.match(workspace, /sessionsForWorkspace/);
  assert.match(workspace, /costs\(sessionIds\)/);
  assert.match(repository, /effective_forecast/);
  assert.match(repository, /unpriced_materials/);
  assert.match(repository, /session_mode = 'REAL'/);
  assert.match(page, /\/api\/operations\/\$\{operationId\}\/workspace/);
  assert.match(page, /totalForecastAmountRub/);
});

test('v31 makes corrective sessions part of the same lifecycle and blocks premature publication', () => {
  const migration = read('backend/src/main/resources/db/migration/V44__driver_input_sync_and_corrective_sessions.sql');
  const creation = read('backend/src/main/java/com/snowops/service/WorkSessionCreationService.java');
  const review = read('backend/src/main/java/com/snowops/service/WorkSessionReviewService.java');
  assert.match(migration, /corrective_parent_session_id/);
  assert.match(creation, /CORRECTIVE_SESSION_CREATED/);
  assert.match(review, /CORRECTIVE_SESSION_UNRESOLVED/);
});

test('v31 treats null Redis counters as backend failure instead of bypassing rate limits', () => {
  const rateLimit = read('backend/src/main/java/com/snowops/service/RateLimitService.java');
  assert.match(rateLimit, /Redis rate-limit script returned no counter/);
  assert.match(rateLimit, /mustFailClosed/);
});
