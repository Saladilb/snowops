import { spawn } from 'node:child_process'
import { existsSync } from 'node:fs'
import { mkdtemp, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import path from 'node:path'

const baseUrl = process.env.SNOWOPS_E2E_BASE_URL || 'http://localhost:8080'
const adminPassword = process.env.SNOWOPS_E2E_ADMIN_PASSWORD || 'snowops-demo'
const productionMode = process.env.SNOWOPS_E2E_PRODUCTION === 'true'
const ignoreCertificateErrors = process.env.SNOWOPS_E2E_IGNORE_CERTIFICATE_ERRORS === 'true'
if (ignoreCertificateErrors) process.env.NODE_TLS_REJECT_UNAUTHORIZED = '0'
const executable = process.env.CHROMIUM_PATH || ['/usr/bin/chromium', '/usr/bin/chromium-browser', '/usr/bin/google-chrome'].find(existsSync)
if (!executable) throw new Error('Set CHROMIUM_PATH to a Chromium executable')
const profile = await mkdtemp(path.join(tmpdir(), 'snowops-cdp-'))
const port = Number(process.env.CHROMIUM_DEBUG_PORT || 9222)
const chromiumArgs = [
  '--headless=new', '--no-sandbox', '--disable-dev-shm-usage', '--disable-gpu',
  `--remote-debugging-port=${port}`, `--user-data-dir=${profile}`, 'about:blank',
]
if (ignoreCertificateErrors) chromiumArgs.splice(chromiumArgs.length - 1, 0, '--ignore-certificate-errors')
const browser = spawn(executable, chromiumArgs, { stdio: ['ignore', 'pipe', 'pipe'] })
let browserErrors = ''
browser.stderr.on('data', chunk => { browserErrors += String(chunk) })
browser.on('error', error => { browserErrors += String(error) })

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms))
async function waitJson(url, attempts = 80) {
  let last
  for (let i = 0; i < attempts; i += 1) {
    try { const response = await fetch(url); if (response.ok) return await response.json() } catch (error) { last = error }
    await sleep(100)
  }
  throw new Error(`Chromium debug endpoint unavailable: ${last || browserErrors}`)
}

class HttpSession {
  constructor(origin) { this.origin = origin; this.cookies = new Map() }
  remember(response) {
    const values = typeof response.headers.getSetCookie === 'function'
      ? response.headers.getSetCookie()
      : String(response.headers.get('set-cookie') || '').split(/,(?=[^;,]+=)/).filter(Boolean)
    for (const value of values) {
      const pair = value.split(';', 1)[0]
      const separator = pair.indexOf('=')
      if (separator > 0) this.cookies.set(pair.slice(0, separator).trim(), pair.slice(separator + 1).trim())
    }
  }
  async json(route, options = {}) {
    const headers = new Headers(options.headers || {})
    if (this.cookies.size) headers.set('Cookie', [...this.cookies].map(([name, value]) => `${name}=${value}`).join('; '))
    const response = await fetch(new URL(route, this.origin), { ...options, headers })
    this.remember(response)
    const text = await response.text()
    if (!response.ok) throw new Error(`${options.method || 'GET'} ${route} failed: ${response.status} ${text}`)
    return text ? JSON.parse(text) : null
  }
}

class Cdp {
  constructor(url) {
    this.next = 1; this.pending = new Map(); this.events = new Map(); this.errors = []
    this.socket = new WebSocket(url)
  }
  async open() {
    await new Promise((resolve, reject) => {
      this.socket.addEventListener('open', resolve, { once: true })
      this.socket.addEventListener('error', reject, { once: true })
    })
    this.socket.addEventListener('message', event => {
      const message = JSON.parse(event.data)
      if (message.id) {
        const item = this.pending.get(message.id); if (!item) return
        this.pending.delete(message.id); message.error ? item.reject(new Error(message.error.message)) : item.resolve(message.result)
        return
      }
      if (message.method === 'Runtime.exceptionThrown') this.errors.push(message.params.exceptionDetails.text || 'page exception')
      const listeners = this.events.get(message.method) || []
      this.events.set(message.method, listeners.filter(listener => !listener(message.params)))
    })
  }
  send(method, params = {}) {
    return new Promise((resolve, reject) => {
      const id = this.next++; this.pending.set(id, { resolve, reject })
      this.socket.send(JSON.stringify({ id, method, params }))
    })
  }
  wait(method, predicate = () => true, timeout = 15000) {
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error(`Timed out waiting for ${method}`)), timeout)
      const listener = params => { if (!predicate(params)) return false; clearTimeout(timer); resolve(params); return true }
      this.events.set(method, [...(this.events.get(method) || []), listener])
    })
  }
  async eval(expression) {
    const result = await this.send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true })
    if (result.exceptionDetails) throw new Error(result.exceptionDetails.text)
    return result.result.value
  }
  async navigate(url) {
    this.errors.length = 0
    const loaded = this.wait('Page.loadEventFired')
    await this.send('Page.navigate', { url })
    await loaded
    await this.eval(`new Promise(resolve => document.readyState === 'complete' ? resolve() : addEventListener('load', resolve, {once:true}))`)
  }
  close() { this.socket.close() }
}

function assert(condition, message) { if (!condition) throw new Error(message) }
async function waitFor(cdp, expression, label, attempts = 150) {
  for (let i = 0; i < attempts; i += 1) {
    if (await cdp.eval(expression)) return
    await sleep(100)
  }
  throw new Error(`Timed out: ${label}`)
}
async function clickText(cdp, text) {
  const clicked = await cdp.eval(`(() => { const value=${JSON.stringify(text)}; const button=[...document.querySelectorAll('button')].find(item=>item.textContent.includes(value)); if(!button||button.disabled)return false; button.click(); return true })()`)
  assert(clicked, `Clickable button not found: ${text}`)
}
async function assertAccessibleControls(cdp, pageName) {
  const issues = await cdp.eval(`(() => [...document.querySelectorAll('button,input,select,textarea,a[href]')]
    .filter(element => {
      if (element instanceof HTMLInputElement && element.type === 'hidden') return false;
      const style=getComputedStyle(element); if(style.display==='none'||style.visibility==='hidden') return false;
      const labelledBy=(element.getAttribute('aria-labelledby')||'').split(/\\s+/).filter(Boolean).map(id=>document.getElementById(id)?.textContent||'').join(' ');
      const labels='labels' in element && element.labels ? [...element.labels].map(label=>label.textContent||'').join(' ') : '';
      const name=[element.getAttribute('aria-label'),labelledBy,labels,element.getAttribute('title'),element.textContent].filter(Boolean).join(' ').trim();
      return !name;
    }).map(element => element.outerHTML.slice(0,180)))()`)
  assert(issues.length === 0, `${pageName} has controls without accessible names: ${issues.join('; ')}`)
}

async function createBrowserLifecycleSession() {
  const admin = new HttpSession(baseUrl)
  await admin.json('/api/auth/login', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: 'admin', password: adminPassword }),
  })
  const csrf = await admin.json('/api/auth/csrf')
  const headers = { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrf.token }
  const settlements = await admin.json('/api/settlements')
  const settlement = settlements.find(item => item.publicSlug === 'lesnoy-bereg') || settlements[0]
  assert(settlement, 'Browser E2E settlement missing')
  const [contractors, vehicles, weather, plans] = await Promise.all([
    admin.json(`/api/settlements/${settlement.id}/contractors`),
    admin.json(`/api/settlements/${settlement.id}/vehicles`),
    admin.json(`/api/settlements/${settlement.id}/weather-events`),
    admin.json(`/api/settlements/${settlement.id}/cleaning-plans`),
  ])
  const contractor = contractors[0]
  const vehicle = vehicles.find(item => !item.contractorId || item.contractorId === contractor?.id) || vehicles[0]
  assert(contractor && vehicle && weather[0] && plans[0], 'Browser E2E reference data missing')
  const created = await admin.json('/api/work-sessions', {
    method: 'POST',
    headers: { ...headers, 'Idempotency-Key': `browser-e2e-${crypto.randomUUID()}` },
    body: JSON.stringify({
      settlementId: settlement.id, weatherEventId: weather[0].id, cleaningPlanId: plans[0].id,
      contractorId: contractor.id, vehicleId: vehicle.id, driverName: 'Browser E2E driver',
      reason: 'Browser E2E driver lifecycle', sessionMode: 'TEST', hourlyRateRub: 3000, minBillableMinutes: 0,
      plannedComment: 'Automated browser lifecycle verification', publicComment: 'Automated test data',
      mediaCaptureEnabled: false, photoIntervalSeconds: 60, videoCaptureEnabled: false,
      videoClipSeconds: 10, videoIntervalSeconds: 120,
    }),
  })
  assert(created.driverPath, 'Browser E2E driver bootstrap path missing')
  return { admin, settlement, created }
}

try {
  await waitJson(`http://127.0.0.1:${port}/json/version`)
  const createdTarget = await fetch(`http://127.0.0.1:${port}/json/new?about:blank`, { method: 'PUT' }).then(response => response.json())
  const cdp = new Cdp(createdTarget.webSocketDebuggerUrl); await cdp.open()
  await cdp.send('Page.enable'); await cdp.send('Runtime.enable'); await cdp.send('Network.enable')

  if (!productionMode) {
    for (const viewport of [{ width: 1440, height: 900, mobile: false }, { width: 412, height: 915, mobile: true }]) {
      await cdp.send('Emulation.setDeviceMetricsOverride', { width: viewport.width, height: viewport.height, deviceScaleFactor: 1, mobile: viewport.mobile })
      await cdp.navigate(`${baseUrl}/p/lesnoy-bereg`)
      await waitFor(cdp, `document.body.innerText.includes('Публичный зимний статус')`, 'public page text')
      assert(await cdp.eval(`Boolean(document.querySelector('main.public-page') && document.querySelector('.public-map-section'))`), 'Public page structure missing')
      await assertAccessibleControls(cdp, `public ${viewport.mobile ? 'mobile' : 'desktop'}`)
      assert(cdp.errors.length === 0, `Public page exceptions: ${cdp.errors.join('; ')}`)
    }
  }

  await cdp.send('Emulation.clearDeviceMetricsOverride')
  await cdp.navigate(`${baseUrl}/login`)
  await waitFor(cdp, `Boolean(document.querySelector('input[aria-label="Логин"], input[name="username"], input[type="text"]'))`, 'login form')
  await assertAccessibleControls(cdp, 'login')
  await cdp.eval(`(() => {
    const inputs=[...document.querySelectorAll('input')]; const user=inputs.find(i=>i.getAttribute('aria-label')==='Логин'||i.name==='username'||i.type==='text');
    const password=inputs.find(i=>i.getAttribute('aria-label')==='Пароль'||i.name==='password'||i.type==='password');
    const set=(el,value)=>{const setter=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;setter.call(el,value);el.dispatchEvent(new Event('input',{bubbles:true}));};
    set(user,'admin'); set(password,${JSON.stringify(adminPassword)}); [...document.querySelectorAll('button')].find(b=>b.textContent.includes('Войти')).click(); return true;
  })()`)
  await waitFor(cdp, `location.pathname.startsWith('/admin/settlements')`, 'admin redirect')
  assert(await cdp.eval(`Boolean(document.querySelector('nav')) && document.body.innerText.toLowerCase().includes('пилотный контур')`), 'Admin dashboard not rendered')
  await assertAccessibleControls(cdp, 'admin dashboard')
  assert(cdp.errors.length === 0, `Admin page exceptions: ${cdp.errors.join('; ')}`)

  const lifecycle = await createBrowserLifecycleSession()
  const origin = new URL(baseUrl).origin
  await cdp.send('Browser.setPermission', { origin, permission: { name: 'geolocation' }, setting: 'granted' })
  await cdp.send('Emulation.setGeolocationOverride', { latitude: 55.7905, longitude: 49.1121, accuracy: 5 })
  await cdp.navigate(new URL(lifecycle.created.driverPath, baseUrl).href)
  await waitFor(cdp, `document.body.innerText.includes('Тестовый доказательный маршрут')`, 'driver bootstrap exchange')
  await assertAccessibleControls(cdp, 'driver planned')
  await cdp.eval(`(() => {
    const name=document.querySelector('.driver-consent-form input:not([type="checkbox"])');
    const checkbox=document.querySelector('.driver-consent-form input[type="checkbox"]');
    const setter=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set; setter.call(name,'Browser E2E driver'); name.dispatchEvent(new Event('input',{bubbles:true}));
    checkbox.click(); return true;
  })()`)
  await clickText(cdp, 'Начать тестовый проезд')
  await waitFor(cdp, `document.body.innerText.includes('GPS работает')`, 'browser geolocation start')

  for (const point of [
    { latitude: 55.7907, longitude: 49.1124, accuracy: 5 },
    { latitude: 55.7909, longitude: 49.1128, accuracy: 5 },
    { latitude: 55.7911, longitude: 49.1132, accuracy: 5 },
  ]) {
    await cdp.send('Emulation.setGeolocationOverride', point)
    await sleep(500)
  }

  await cdp.navigate(`${baseUrl}/driver`)
  await waitFor(cdp, `document.body.innerText.includes('GPS работает') || document.body.innerText.includes('Получаем координаты')`, 'driver cookie reload')
  await assertAccessibleControls(cdp, 'driver active after reload')
  await cdp.send('Network.emulateNetworkConditions', { offline: true, latency: 0, downloadThroughput: 0, uploadThroughput: 0 })
  await clickText(cdp, 'Завершить тест')
  await waitFor(cdp, `document.body.innerText.includes('Завершение сохранено на телефоне')`, 'offline durable completion')
  await cdp.send('Network.emulateNetworkConditions', { offline: false, latency: 0, downloadThroughput: -1, uploadThroughput: -1 })
  await cdp.eval(`window.dispatchEvent(new Event('online')); true`)
  await waitFor(cdp, `document.body.innerText.includes('Тест зафиксирован')`, 'reconnected completion', 250)
  await assertAccessibleControls(cdp, 'driver completed')
  assert(cdp.errors.length === 0, `Driver lifecycle exceptions: ${cdp.errors.join('; ')}`)

  const details = await lifecycle.admin.json(`/api/work-sessions/${lifecycle.created.id}`)
  assert(details.status === 'COMPLETED', `Browser lifecycle status is ${details.status}`)
  assert(Array.isArray(details.track) && details.track.length > 0, 'Browser lifecycle did not persist GPS points')
  assert(details.cost && Number(details.cost.totalMinutes) >= 0, 'Browser lifecycle did not calculate cost')

  await cdp.navigate(`${baseUrl}/admin/work-sessions/${lifecycle.created.id}`)
  await waitFor(cdp, `document.body.innerText.includes('Browser E2E driver lifecycle')`, 'admin session detail')
  await assertAccessibleControls(cdp, 'admin session detail')

  await cdp.navigate(`${baseUrl}/driver`)
  await waitFor(cdp, `document.body.innerText.includes('Тест зафиксирован')`, 'completed driver cookie')
  console.log(`CDP browser acceptance passed: ${productionMode ? 'production TLS' : 'desktop/mobile'}, admin, accessibility and full offline driver lifecycle`)
  cdp.close()
} finally {
  browser.kill('SIGTERM')
  await rm(profile, { recursive: true, force: true })
}
