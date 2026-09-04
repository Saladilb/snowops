import type { EvidenceMediaType } from './types'
import { requestValue, transactionDone } from './indexedDb'

export interface QueuedEvidence {
  id?: number
  queueKey: string
  blob: Blob
  mediaType: EvidenceMediaType
  capturedAt: string
  lat?: number
  lon?: number
  accuracyM?: number
  durationSeconds?: number
  uploadBlockedReason?: string
  uploadBlockedAt?: string
}

export interface EvidenceQueueStats {
  count: number
  totalBytes: number
  oldestCapturedAt?: string
  blockedCount: number
}

const databaseName = 'snowops-evidence-v2'
const storeName = 'evidence'
export const MAX_EVIDENCE_QUEUE_ITEMS = 120
export const MAX_EVIDENCE_QUEUE_BYTES = 250 * 1024 * 1024
export const EVIDENCE_QUEUE_TTL_MS = 48 * 60 * 60 * 1000

export class EvidenceQueueCapacityError extends Error {
  constructor() {
    super('Локальный медиабуфер заполнен. Автофиксация остановлена до восстановления сети; GPS продолжает записываться.')
  }
}

const openDatabase = () => new Promise<IDBDatabase>((resolve, reject) => {
  if (!('indexedDB' in window)) {
    reject(new Error('IndexedDB недоступен'))
    return
  }
  const request = indexedDB.open(databaseName, 1)
  request.onupgradeneeded = () => {
    const database = request.result
    if (!database.objectStoreNames.contains(storeName)) {
      const store = database.createObjectStore(storeName, { keyPath: 'id', autoIncrement: true })
      store.createIndex('queueKey', 'queueKey', { unique: false })
    }
  }
  request.onsuccess = () => resolve(request.result)
  request.onerror = () => reject(request.error || new Error('Не удалось открыть медиабуфер'))
})

export async function queuedEvidence(queueKey: string): Promise<QueuedEvidence[]> {
  const database = await openDatabase()
  try {
    const transaction = database.transaction(storeName, 'readonly')
    const items = await requestValue(transaction.objectStore(storeName).index('queueKey').getAll(queueKey)) as QueuedEvidence[]
    await transactionDone(transaction)
    return items.sort((first, second) => (first.id || 0) - (second.id || 0))
  } finally {
    database.close()
  }
}


export async function updateEvidence(item: QueuedEvidence) {
  if (item.id == null) throw new Error('Медиафайл не имеет локального идентификатора.')
  const database = await openDatabase()
  try {
    const transaction = database.transaction(storeName, 'readwrite')
    transaction.objectStore(storeName).put(item)
    await transactionDone(transaction)
  } finally {
    database.close()
  }
}

export async function markEvidenceBlocked(item: QueuedEvidence, reason: string, blockedAt = new Date().toISOString()) {
  await updateEvidence({ ...item, uploadBlockedReason: reason, uploadBlockedAt: blockedAt })
}

export async function removeEvidence(id: number) {
  const database = await openDatabase()
  try {
    const transaction = database.transaction(storeName, 'readwrite')
    transaction.objectStore(storeName).delete(id)
    await transactionDone(transaction)
  } finally {
    database.close()
  }
}

export async function clearEvidenceQueue(queueKey: string) {
  for (const item of await queuedEvidence(queueKey)) {
    if (item.id != null) await removeEvidence(item.id)
  }
}


/** Marks old items for explicit recovery instead of silently deleting evidence. */
export async function pruneExpiredEvidence(now = Date.now()): Promise<number> {
  const expiredBefore = now - EVIDENCE_QUEUE_TTL_MS
  const database = await openDatabase()
  try {
    const transaction = database.transaction(storeName, 'readwrite')
    const store = transaction.objectStore(storeName)
    const request = store.openCursor()
    let marked = 0
    request.onsuccess = () => {
      const cursor = request.result
      if (!cursor) return
      const item = cursor.value as QueuedEvidence
      const timestamp = Date.parse(item.capturedAt)
      if ((!Number.isFinite(timestamp) || timestamp < expiredBefore) && !item.uploadBlockedReason) {
        cursor.update({ ...item, uploadBlockedReason: 'LOCAL_RETENTION_EXPIRED', uploadBlockedAt: new Date(now).toISOString() })
        marked += 1
      }
      cursor.continue()
    }
    await transactionDone(transaction)
    return marked
  } finally {
    database.close()
  }
}

/** Marks old items in one session queue; data remains until acknowledged or explicitly removed. */
export async function pruneEvidenceQueue(queueKey: string, now = Date.now()): Promise<number> {
  const expiredBefore = now - EVIDENCE_QUEUE_TTL_MS
  let marked = 0
  for (const item of await queuedEvidence(queueKey)) {
    const timestamp = Date.parse(item.capturedAt)
    if ((!Number.isFinite(timestamp) || timestamp < expiredBefore) && !item.uploadBlockedReason) {
      await markEvidenceBlocked(item, 'LOCAL_RETENTION_EXPIRED', new Date(now).toISOString())
      marked += 1
    }
  }
  return marked
}

export async function evidenceQueueStats(queueKey: string): Promise<EvidenceQueueStats> {
  const items = await queuedEvidence(queueKey)
  return {
    count: items.length,
    totalBytes: items.reduce((total, item) => total + item.blob.size, 0),
    oldestCapturedAt: items[0]?.capturedAt,
    blockedCount: items.filter(item => !!item.uploadBlockedReason).length,
  }
}

export async function enqueueEvidence(item: QueuedEvidence) {
  const stats = await evidenceQueueStats(item.queueKey)
  if (stats.count >= MAX_EVIDENCE_QUEUE_ITEMS || stats.totalBytes + item.blob.size > MAX_EVIDENCE_QUEUE_BYTES) {
    throw new EvidenceQueueCapacityError()
  }
  const estimate = await navigator.storage?.estimate?.().catch(() => undefined)
  if (estimate?.quota != null && estimate.usage != null && estimate.quota - estimate.usage < item.blob.size * 1.25) {
    throw new EvidenceQueueCapacityError()
  }
  const database = await openDatabase()
  try {
    const transaction = database.transaction(storeName, 'readwrite')
    transaction.objectStore(storeName).add(item)
    await transactionDone(transaction)
  } finally {
    database.close()
  }
}
