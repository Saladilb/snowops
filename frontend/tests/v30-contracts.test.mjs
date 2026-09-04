import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const read = relative => fs.readFileSync(path.join(root, relative), 'utf8');

test('v30 production release deploys immutable prebuilt images only', () => {
  const compose = read('docker-compose.prod.yml');
  assert.equal(/^\s*build:/m.test(compose), false);
  assert.match(compose, /SNOWOPS_BACKEND_IMAGE:\?set immutable/);
  assert.match(compose, /SNOWOPS_FRONTEND_IMAGE:\?set immutable/);
  assert.doesNotMatch(compose, /snowops-(?:backend|frontend):local/);
  assert.match(read('scripts/release_manifest.py'), /runtimeFiles/);
  assert.match(read('scripts/release_manifest.py'), /source archive/);
});

test('v30 protects metrics and applies tiered fail-secure Redis degradation in production', () => {
  const filter = read('backend/src/main/java/com/snowops/security/MetricsTokenFilter.java');
  const production = read('backend/src/main/resources/application-prod.yml');
  const prometheus = read('deploy/monitoring/prometheus.yml');
  assert.match(filter, /\/actuator\/prometheus/);
  assert.match(filter, /MessageDigest\.isEqual/);
  assert.match(production, /redis-failure-mode:\s*\$\{SNOWOPS_RATE_LIMIT_REDIS_FAILURE_MODE:TIERED_FAIL_SECURE\}/);
  assert.match(prometheus, /credentials_file:\s*\/run\/secrets\/snowops_metrics_token/);
});

test('v30 adds executable concurrency, migration and security proof suites', () => {
  const postgis = read('backend/src/test/java/com/snowops/integration/FlywayPostgisIT.java');
  const upgrade = read('backend/src/test/java/com/snowops/integration/FlywayUpgradeIT.java');
  const security = read('backend/src/test/java/com/snowops/integration/SecurityBoundaryIT.java');
  for (const name of [
    'concurrentIdempotencyReplayExecutesActionExactlyOnce',
    'concurrentSessionCreationCannotSplitOperationWeather',
    'v43DatabaseGuardsOperationWeatherAndSettlementBoundaries',
  ]) assert.match(postgis, new RegExp(name));
  assert.match(upgrade, /v43NormalizesOneConsistentLegacyWeatherEvent/);
  assert.match(upgrade, /v43FailsClosedForAmbiguousLegacyWeatherEvents/);
  assert.match(security, /authenticatedViewerCannotCrossSettlementBoundaryOrOpenAdminDiagnostics/);
  assert.match(security, /prometheusEndpointRequiresDedicatedBearerTokenAtApplicationBoundary/);
});

test('v30 decomposes the main backend and frontend hotspots behind stable facades', () => {
  const trackingFacade = read('backend/src/main/java/com/snowops/data/TrackingRepository.java');
  for (const delegate of [
    'TrackingPauseRepository',
    'GpsIngestionRepository',
    'CoverageWorkRepository',
    'CoverageQueryRepository',
  ]) assert.match(trackingFacade, new RegExp(delegate));

  const typeBarrel = read('frontend/src/types.ts');
  for (const domain of [
    './types/settlement',
    './types/tracking',
    './types/finance',
    './types/report',
    './types/security',
  ]) assert.match(typeBarrel, new RegExp(domain.replaceAll('/', '\\/')));

  const driver = read('frontend/src/pages/DriverPage.tsx');
  assert.match(driver, /useDriverMediaCapture/);
  assert.match(driver, /useOnlineStatus/);
  assert.match(driver, /useWakeLock/);

  const operations = read('frontend/src/pages/OperationsPage.tsx');
  assert.match(operations, /completedSessionsAwaitingReview/);
  assert.match(operations, /openFinancialDisputes/);

  const session = read('frontend/src/pages/SessionDetailPage.tsx');
  assert.match(session, /SessionReviewForm/);
  assert.match(session, /CoverageOverrideControl/);
  assert.match(session, /ReportLifecyclePanel/);
});
