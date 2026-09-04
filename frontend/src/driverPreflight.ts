export interface DriverPreflightResult {
  ok: boolean
  issues: string[]
  warnings: string[]
  storageFreeBytes?: number
  storagePersistent?: boolean
}

export interface DriverPreflightOptions {
  requestPersistence?: boolean
}

type PermissionStateValue = 'granted' | 'denied' | 'prompt' | 'unsupported'

async function geolocationPermission(): Promise<PermissionStateValue> {
  try {
    if (!navigator.permissions?.query) return 'unsupported'
    return (await navigator.permissions.query({ name: 'geolocation' })).state
  } catch {
    return 'unsupported'
  }
}

async function storagePersistence(requestPersistence: boolean): Promise<boolean | undefined> {
  try {
    if (!navigator.storage?.persisted) return undefined
    if (await navigator.storage.persisted()) return true
    if (!requestPersistence || !navigator.storage.persist) return false
    return await navigator.storage.persist()
  } catch {
    return undefined
  }
}

export async function driverPreflight(options: DriverPreflightOptions = {}): Promise<DriverPreflightResult> {
  const issues: string[] = []
  const warnings: string[] = []
  const localDevelopment = ['localhost', '127.0.0.1'].includes(window.location.hostname)
  if (!window.isSecureContext && !localDevelopment) issues.push('Страница открыта без HTTPS: браузер может запретить GPS и камеру.')
  if (!navigator.geolocation) issues.push('Браузер не поддерживает геолокацию.')
  if (!('indexedDB' in window)) issues.push('Нет локального хранилища: при потере сети GPS сохранить не удастся.')
  const permission = await geolocationPermission()
  if (permission === 'denied') issues.push('Доступ к геолокации запрещён в настройках браузера.')

  const estimate = await navigator.storage?.estimate?.().catch(() => undefined)
  const free = estimate?.quota != null && estimate.usage != null ? Math.max(0, estimate.quota - estimate.usage) : undefined
  if (free != null && free < 20 * 1024 * 1024) {
    issues.push('На устройстве осталось меньше 20 МБ для офлайн-GPS и медиа.')
  } else if (free != null && free < 100 * 1024 * 1024) {
    warnings.push('На устройстве осталось меньше 100 МБ. Не записывайте длинные видеоклипы без устойчивой сети.')
  }

  const persistent = await storagePersistence(Boolean(options.requestPersistence))
  if (persistent === false) {
    warnings.push('Браузер не гарантирует постоянное хранение офлайн-данных. Не очищайте данные сайта до полной синхронизации.')
  }
  if (!navigator.onLine) warnings.push('Сети сейчас нет. Старт возможен, но GPS будет храниться только на этом устройстве.')

  return { ok: issues.length === 0, issues, warnings, storageFreeBytes: free, storagePersistent: persistent }
}
