import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'

const sw = readFileSync(new URL('../public/sw.js', import.meta.url), 'utf8')
const printScript = readFileSync(new URL('../public/print-report.js', import.meta.url), 'utf8')
const nginx = readFileSync(new URL('../nginx/default.conf', import.meta.url), 'utf8')
const main = readFileSync(new URL('../src/main.tsx', import.meta.url), 'utf8')
const productionNginx = readFileSync(new URL('../../deploy/nginx/default.conf.template', import.meta.url), 'utf8')
const manifest = JSON.parse(readFileSync(new URL('../public/manifest.webmanifest', import.meta.url), 'utf8'))
const application = readFileSync(new URL('../../backend/src/main/resources/application.yml', import.meta.url), 'utf8')
const productionApplication = readFileSync(new URL('../../backend/src/main/resources/application-prod.yml', import.meta.url), 'utf8')
const productionEnvironment = readFileSync(new URL('../../.env.prod.example', import.meta.url), 'utf8')
const productionCompose = readFileSync(new URL('../../docker-compose.prod.yml', import.meta.url), 'utf8')
const driverPage = readFileSync(new URL('../src/pages/DriverPage.tsx', import.meta.url), 'utf8')

test('service worker uses the current shell generation and excludes private endpoints', () => {
  assert.match(sw, /snowops-shell-v44/)
  assert.doesNotMatch(sw, /snowops-shell-v10/)
  for (const prefix of ["'/api/'", "'/public/'", "'/actuator/'", "'/swagger-ui'"]) {
    assert.ok(sw.includes(prefix), `missing private cache exclusion ${prefix}`)
  }
})


test('manifest provides installable any and maskable PWA icons', () => {
  const declared = new Set((manifest.icons ?? []).map(icon => `${icon.sizes}:${icon.purpose}`))
  for (const required of ['192x192:any', '512x512:any', '192x192:maskable', '512x512:maskable']) {
    assert.ok(declared.has(required), `missing PWA icon ${required}`)
  }
  assert.match(sw, /snowops-maskable-512\.png/)
})

test('print action is implemented by a CSP-compatible external script', () => {
  assert.match(printScript, /addEventListener\('click'/)
  assert.doesNotMatch(printScript, /onclick=/)
})


test('nginx and registration force service-worker revalidation without dropping security headers', () => {
  assert.match(nginx, /location = \/sw\.js/)
  assert.match(nginx, /location = \/print-report\.js/)
  assert.match(nginx, /no-cache, no-store, must-revalidate/)
  const explicitHeaderLocations = nginx.match(/location [^{]+\{[\s\S]*?\n    \}/g) ?? []
  for (const block of explicitHeaderLocations.filter(value => value.includes('add_header'))) {
    assert.match(block, /X-Content-Type-Options nosniff/, `security headers missing from ${block.split('\n')[0]}`)
    assert.match(block, /Content-Security-Policy/, `CSP missing from ${block.split('\n')[0]}`)
  }
  assert.match(main, /updateViaCache: 'none'/)
})

test('production upload limits and runtime configuration remain aligned end to end', () => {
  assert.match(productionNginx, /client_max_body_size 210m/)
  assert.match(productionNginx, /proxy_read_timeout 120s/)
  assert.match(productionNginx, /proxy_send_timeout 120s/)
  assert.match(productionApplication, /max-file-size: \${SNOWOPS_PROD_MAX_FILE_SIZE:200MB}/)
  assert.match(productionApplication, /max-request-size: \${SNOWOPS_PROD_MAX_REQUEST_SIZE:210MB}/)
  const configuredVariables = new Set(
    [...`${application}\n${productionApplication}`.matchAll(/\$\{(SNOWOPS_[A-Z0-9_]+)/g)].map(match => match[1])
  )
  const fixedProductionVariables = new Set([
    'SNOWOPS_DRIVER_SESSION_SECURE_COOKIE', 'SNOWOPS_TELEMETRY_REQUIRE_SIGNATURE',
    'SNOWOPS_TRUST_FORWARDED_FOR', 'SNOWOPS_FEATURE_TEST_ROUTE_ENABLED', 'SNOWOPS_FEATURE_MEDIA_CAPTURE_ENABLED',
    'SNOWOPS_OPENAPI_ENABLED', 'SNOWOPS_SWAGGER_ENABLED', 'SNOWOPS_MEDIA_STORAGE_PATH',
    'SNOWOPS_MEDIA_MAX_FILE_SIZE_BYTES', 'SNOWOPS_PROD_MAX_FILE_SIZE', 'SNOWOPS_PROD_MAX_REQUEST_SIZE',
    'SNOWOPS_METRICS_TOKEN_PATH', 'SNOWOPS_NOTIFICATION_LEGACY_FALLBACK_ENABLED', 'SNOWOPS_WEBHOOK_ALLOW_HTTP'
  ])
  for (const variable of configuredVariables) {
    assert.ok(productionCompose.includes(`${variable}:`), `missing production key ${variable}`)
    if (!fixedProductionVariables.has(variable)) {
      assert.match(productionCompose, new RegExp(`${variable}:\\s*\"?\\$\\{${variable}`), `missing production passthrough ${variable}`)
      assert.ok(productionEnvironment.includes(`${variable}=`), `missing production environment documentation ${variable}`)
    }
  }
  for (const variable of fixedProductionVariables) {
    assert.ok(!productionEnvironment.includes(`${variable}=`), `fixed production policy must not be presented as configurable: ${variable}`)
  }
  assert.match(productionCompose, /test: \["CMD", "curl", "-fsS", "http:\/\/localhost:8080\/actuator\/health\/readiness"\]/)
  assert.doesNotMatch(productionCompose, /^\s+build:/m)
  const legacy = productionNginx.match(/location ~ \^\/driver\/[^}]+\}/s)?.[0] ?? ''
  assert.match(legacy, /access_log off/)
  assert.match(legacy, /Strict-Transport-Security/)
  assert.match(legacy, /Content-Security-Policy/)
})

test('temporary auth backend failures are not rendered as a false logout', () => {
  assert.match(main, /state === 'error'/)
  assert.match(main, /caught\.status === 401/)
  assert.doesNotMatch(main, /\? 'denied' : 'denied'/)
})


test('remote administrative status stops driver capture without waiting for reload', () => {
  assert.match(driverPage, /state\.status !== 'ACTIVE'/)
  assert.match(driverPage, /stopTrackingLocally\(\)/)
  assert.match(driverPage, /GPS и камера немедленно остановлены/)
  assert.match(driverPage, /checkRemoteState\(\)/)
  assert.match(driverPage, /10000/)
})
