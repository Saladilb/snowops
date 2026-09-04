const PREFIX = 'snowops-admin-action-v1:'
const TTL_MS = 24 * 60 * 60 * 1000
const MAX_ENTRIES = 100
const memory = new Map<string, string>()

export interface PendingAdminAction {
  storageKey: string
  idempotencyKey: string
}

interface StoredAction {
  idempotencyKey: string
  createdAt: number
}

function randomKey(): string {
  if (globalThis.crypto?.randomUUID) return globalThis.crypto.randomUUID()
  if (globalThis.crypto?.getRandomValues) {
    const bytes = globalThis.crypto.getRandomValues(new Uint8Array(16))
    bytes[6] = (bytes[6] & 0x0f) | 0x40
    bytes[8] = (bytes[8] & 0x3f) | 0x80
    const hex = [...bytes].map(byte => byte.toString(16).padStart(2, '0')).join('')
    return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
  }
  return `snowops-${Date.now()}-${Math.random().toString(36).slice(2)}`
}

async function sha256(value: string): Promise<string> {
  if (globalThis.crypto?.subtle) {
    const digest = await globalThis.crypto.subtle.digest('SHA-256', new TextEncoder().encode(value))
    return [...new Uint8Array(digest)].map(byte => byte.toString(16).padStart(2, '0')).join('')
  }
  // Fallback is namespacing only; the server still validates request SHA-256 independently.
  let hash = 2166136261
  for (let index = 0; index < value.length; index += 1) hash = Math.imul(hash ^ value.charCodeAt(index), 16777619)
  return `${(hash >>> 0).toString(16).padStart(8, '0')}-${value.length}`
}

function read(storageKey: string): string | null {
  try { return globalThis.localStorage?.getItem(storageKey) || memory.get(storageKey) || null }
  catch { return memory.get(storageKey) || null }
}

function write(storageKey: string, value: string): void {
  memory.set(storageKey, value)
  try { globalThis.localStorage?.setItem(storageKey, value) } catch { /* memory fallback */ }
}

function remove(storageKey: string): void {
  memory.delete(storageKey)
  try { globalThis.localStorage?.removeItem(storageKey) } catch { /* memory fallback */ }
}

function prune(now: number): void {
  const entries: Array<{ key: string; createdAt: number }> = []
  try {
    for (let index = 0; index < globalThis.localStorage.length; index += 1) {
      const key = globalThis.localStorage.key(index)
      if (!key?.startsWith(PREFIX)) continue
      try {
        const parsed = JSON.parse(globalThis.localStorage.getItem(key) || '') as StoredAction
        if (!parsed.createdAt || now - parsed.createdAt > TTL_MS) remove(key)
        else entries.push({ key, createdAt: parsed.createdAt })
      } catch { remove(key) }
    }
  } catch { /* localStorage unavailable */ }
  if (entries.length > MAX_ENTRIES) {
    entries.sort((a, b) => a.createdAt - b.createdAt)
    entries.slice(0, entries.length - MAX_ENTRIES).forEach(entry => remove(entry.key))
  }
}

export async function beginAdminAction(method: string, path: string, body: BodyInit | null | undefined): Promise<PendingAdminAction | null> {
  const normalizedMethod = method.toUpperCase()
  if (['GET', 'HEAD', 'OPTIONS'].includes(normalizedMethod) || path.startsWith('/api/driver/') || path.startsWith('/api/auth/')) return null
  const bodyText = typeof body === 'string' ? body : body == null ? '' : '[non-text-body]'
  const fingerprint = await sha256(`${normalizedMethod}\n${path}\n${bodyText}`)
  const storageKey = `${PREFIX}${fingerprint}`
  const now = Date.now()
  prune(now)
  const existing = read(storageKey)
  if (existing) {
    try {
      const parsed = JSON.parse(existing) as StoredAction
      if (parsed.idempotencyKey && now - parsed.createdAt <= TTL_MS) {
        return { storageKey, idempotencyKey: parsed.idempotencyKey }
      }
    } catch { /* replace invalid entry */ }
  }
  const pending = { idempotencyKey: randomKey(), createdAt: now }
  write(storageKey, JSON.stringify(pending))
  return { storageKey, idempotencyKey: pending.idempotencyKey }
}

export function completeAdminAction(action: PendingAdminAction | null | undefined): void {
  if (action) remove(action.storageKey)
}

export function failAdminAction(action: PendingAdminAction | null | undefined, status: number, code?: string): void {
  if (!action) return
  const retryable = status >= 500 || status === 408 || status === 425 || status === 429
    || code === 'IDEMPOTENCY_REQUEST_IN_PROGRESS'
    || code === 'IDEMPOTENCY_RETRY_REQUIRED'
    || code === 'IDEMPOTENCY_RECEIPT_LOST'
  if (!retryable) remove(action.storageKey)
}
