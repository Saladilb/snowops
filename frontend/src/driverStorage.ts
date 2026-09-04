/** Stable non-secret identifier for browser queues. The full driver token is never used as a storage key. */
export function driverQueueKey(token: string): string {
  let hash = 2166136261
  for (let index = 0; index < token.length; index += 1) {
    hash ^= token.charCodeAt(index)
    hash = Math.imul(hash, 16777619)
  }
  return `driver-${(hash >>> 0).toString(36)}-${token.length}`
}

const SESSION_KEY = 'snowops-driver-session-id'

export function storedDriverSessionId(): string | null {
  try { return localStorage.getItem(SESSION_KEY) } catch { return null }
}

export function rememberDriverSessionId(sessionId: string): void {
  try { localStorage.setItem(SESSION_KEY, sessionId) } catch { /* optional hint only; cookie and IndexedDB remain authoritative */ }
}

const LAST_LOCAL_GPS_PREFIX = 'snowops-driver-last-local-gps:'

export function storedLastLocalGpsAt(queueKey: string): string | undefined {
  try { return localStorage.getItem(`${LAST_LOCAL_GPS_PREFIX}${queueKey}`) || undefined } catch { return undefined }
}

export function rememberLastLocalGpsAt(queueKey: string, recordedAt: string): void {
  try {
    const key = `${LAST_LOCAL_GPS_PREFIX}${queueKey}`
    const current = localStorage.getItem(key)
    if (!current || Date.parse(recordedAt) >= Date.parse(current)) localStorage.setItem(key, recordedAt)
  } catch { /* diagnostic metadata only; IndexedDB remains authoritative */ }
}

export function clearLastLocalGpsAt(queueKey: string): void {
  try { localStorage.removeItem(`${LAST_LOCAL_GPS_PREFIX}${queueKey}`) } catch { /* optional metadata */ }
}
