import { requestValue, transactionDone } from './indexedDb'
import { createGpsBatchId, gpsPayloadSha256, type GpsPayloadPoint } from './gpsBatchCore'
import { IncrementalSha256 } from './incrementalSha256'

export interface QueuedGpsPoint {
  id?: number
  queueKey: string
  recordedAt: string
  lat: number
  lon: number
  accuracyM?: number
  speedMps?: number
  headingDeg?: number
  source: 'BROWSER'
  batchId?: string
  payloadSha256?: string
  uploadBlockedReason?: string
  uploadBlockedAt?: string
}

export interface GpsQueueStats {
  count: number
  oldestRecordedAt?: string
  newestRecordedAt?: string
  blockedCount: number
}

const databaseName = 'snowops-gps-v1'
const storeName = 'points'
export const MAX_GPS_QUEUE_POINTS = 25_000
export const GPS_QUEUE_TTL_MS = 48 * 60 * 60 * 1000

export class GpsQueueCapacityError extends Error {
  constructor() {
    super(`GPS-буфер достиг безопасного лимита ${MAX_GPS_QUEUE_POINTS} точек. Восстановите сеть либо скачайте recovery-пакет и после передачи ответственному явно очистите локальные данные.`)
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
  request.onerror = () => reject(request.error || new Error('Не удалось открыть GPS-буфер'))
})


const cursorValue = (request: IDBRequest<IDBCursorWithValue | null>) => new Promise<QueuedGpsPoint | undefined>((resolve, reject) => {
  request.onsuccess = () => resolve(request.result?.value as QueuedGpsPoint | undefined)
  request.onerror = () => reject(request.error || new Error('Не удалось прочитать GPS-буфер'))
})

export async function removeGpsPoints(pointIds: number[]) {
  if (!pointIds.length) return
  const database = await openDatabase()
  try {
    const transaction = database.transaction(storeName, 'readwrite')
    const store = transaction.objectStore(storeName)
    pointIds.forEach(id => store.delete(id))
    await transactionDone(transaction)
  } finally {
    database.close()
  }
}

export async function queuedGpsPoints(queueKey: string, limit?: number): Promise<QueuedGpsPoint[]> {
  const database = await openDatabase()
  try {
    const transaction = database.transaction(storeName, 'readonly')
    const index = transaction.objectStore(storeName).index('queueKey')
    const request = limit == null ? index.getAll(queueKey) : index.getAll(queueKey, limit)
    const items = await requestValue(request) as QueuedGpsPoint[]
    await transactionDone(transaction)
    return items.sort((first, second) => (first.id || 0) - (second.id || 0))
  } finally {
    database.close()
  }
}


export interface GpsJsonlExport {
  parts: BlobPart[]
  sizeBytes: number
  sha256: string
  count: number
}

/** Streams one session queue through an IndexedDB cursor into bounded JSONL chunks. */
export async function exportGpsJsonl(queueKey: string, chunkBytes = 256 * 1024): Promise<GpsJsonlExport> {
  const database = await openDatabase()
  try {
    const transaction = database.transaction(storeName, 'readonly')
    const request = transaction.objectStore(storeName).index('queueKey').openCursor(IDBKeyRange.only(queueKey), 'next')
    const digest = new IncrementalSha256()
    const textEncoder = new TextEncoder()
    const parts: BlobPart[] = []
    let pending = ''
    let pendingBytes = 0
    let sizeBytes = 0
    let count = 0
    request.onsuccess = () => {
      const cursor = request.result
      if (!cursor) {
        if (pending) parts.push(pending)
        return
      }
      const line = `${JSON.stringify(cursor.value as QueuedGpsPoint)}\n`
      const bytes = textEncoder.encode(line)
      digest.update(bytes)
      sizeBytes += bytes.byteLength
      count += 1
      pending += line
      pendingBytes += bytes.byteLength
      if (pendingBytes >= chunkBytes) {
        parts.push(pending)
        pending = ''
        pendingBytes = 0
      }
      cursor.continue()
    }
    request.onerror = () => transaction.abort()
    await transactionDone(transaction)
    return { parts, sizeBytes, sha256: digest.digestHex(), count }
  } finally {
    database.close()
  }
}

export async function updateGpsPoint(item: QueuedGpsPoint) {
  if (item.id == null) throw new Error('GPS-точка не имеет локального идентификатора.')
  const database = await openDatabase()
  try {
    const transaction = database.transaction(storeName, 'readwrite')
    transaction.objectStore(storeName).put(item)
    await transactionDone(transaction)
  } finally {
    database.close()
  }
}

export async function markGpsPointsBlocked(points: QueuedGpsPoint[], reason: string, blockedAt = new Date().toISOString()) {
  if (!points.length) return
  const database = await openDatabase()
  try {
    const transaction = database.transaction(storeName, 'readwrite')
    const store = transaction.objectStore(storeName)
    points.forEach(point => {
      if (point.id == null) throw new Error('GPS-точка не имеет локального идентификатора.')
      store.put({ ...point, uploadBlockedReason: reason, uploadBlockedAt: blockedAt })
    })
    await transactionDone(transaction)
  } finally {
    database.close()
  }
}

/** Marks old points for recovery instead of silently deleting the route. */
export async function pruneExpiredGpsPoints(now = Date.now()): Promise<number> {
  const expiredBefore = now - GPS_QUEUE_TTL_MS
  const database = await openDatabase()
  try {
    const transaction = database.transaction(storeName, 'readwrite')
    const request = transaction.objectStore(storeName).openCursor()
    let marked = 0
    request.onsuccess = () => {
      const cursor = request.result
      if (!cursor) return
      const item = cursor.value as QueuedGpsPoint
      const timestamp = Date.parse(item.recordedAt)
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

export async function pruneGpsQueue(queueKey: string, now = Date.now()): Promise<number> {
  const expiredBefore = now - GPS_QUEUE_TTL_MS
  const points = await queuedGpsPoints(queueKey)
  const expired = points.filter(point => {
    const timestamp = Date.parse(point.recordedAt)
    return (!Number.isFinite(timestamp) || timestamp < expiredBefore) && !point.uploadBlockedReason
  })
  await markGpsPointsBlocked(expired, 'LOCAL_RETENTION_EXPIRED', new Date(now).toISOString())
  return expired.length
}

export async function queuedUploadableGpsPoints(queueKey: string, limit = 200): Promise<QueuedGpsPoint[]> {
  return (await queuedGpsPoints(queueKey)).filter(point => !point.uploadBlockedReason).slice(0, limit)
}

async function gpsQueueCount(queueKey: string): Promise<number> {
  const database = await openDatabase()
  try {
    const transaction = database.transaction(storeName, 'readonly')
    const count = Number(await requestValue(transaction.objectStore(storeName).index('queueKey').count(queueKey)))
    await transactionDone(transaction)
    return count
  } finally {
    database.close()
  }
}

/** Stores one point without rescanning the complete queue on every GPS callback. */
export async function enqueueGpsPoint(item: QueuedGpsPoint): Promise<number> {
  const count = await gpsQueueCount(item.queueKey)
  if (count >= MAX_GPS_QUEUE_POINTS) throw new GpsQueueCapacityError()

  // Safari may auto-close an IndexedDB transaction across an awaited request.
  // The capacity read therefore uses a separate transaction from the write.
  const database = await openDatabase()
  try {
    const transaction = database.transaction(storeName, 'readwrite')
    transaction.objectStore(storeName).add(item)
    await transactionDone(transaction)
    return count + 1
  } finally {
    database.close()
  }
}

/** Reads queue diagnostics in one IndexedDB transaction, including recovery-blocked points. */
export async function gpsQueueStats(queueKey: string): Promise<GpsQueueStats> {
  const database = await openDatabase()
  try {
    const transaction = database.transaction(storeName, 'readonly')
    const index = transaction.objectStore(storeName).index('queueKey')
    const range = IDBKeyRange.only(queueKey)
    const [count, oldest, newest, items] = await Promise.all([
      requestValue(index.count(range)),
      cursorValue(index.openCursor(range, 'next')),
      cursorValue(index.openCursor(range, 'prev')),
      requestValue(index.getAll(range)) as Promise<QueuedGpsPoint[]>,
    ])
    await transactionDone(transaction)
    return {
      count: Number(count),
      oldestRecordedAt: oldest?.recordedAt,
      newestRecordedAt: newest?.recordedAt,
      blockedCount: items.filter(point => !!point.uploadBlockedReason).length,
    }
  } finally {
    database.close()
  }
}

export async function clearGpsQueue(queueKey: string) {
  const database = await openDatabase()
  try {
    const transaction = database.transaction(storeName, 'readwrite')
    const request = transaction.objectStore(storeName).index('queueKey').openKeyCursor(IDBKeyRange.only(queueKey))
    request.onsuccess = () => {
      const cursor = request.result
      if (!cursor) return
      transaction.objectStore(storeName).delete(cursor.primaryKey)
      cursor.continue()
    }
    await transactionDone(transaction)
  } finally {
    database.close()
  }
}

export interface PreparedGpsBatch {
  batchId: string
  payloadSha256: string
  points: QueuedGpsPoint[]
}

const payloadPoint = ({ id: _id, queueKey: _queueKey, batchId: _batchId, payloadSha256: _payloadSha256, uploadBlockedReason: _blockedReason, uploadBlockedAt: _blockedAt, ...point }: QueuedGpsPoint): GpsPayloadPoint => point

async function persistBatchMetadata(points: QueuedGpsPoint[], batchId: string, payloadSha256: string): Promise<void> {
  const database = await openDatabase()
  try {
    const transaction = database.transaction(storeName, 'readwrite')
    const store = transaction.objectStore(storeName)
    points.forEach(point => {
      if (point.id == null) throw new Error('GPS-точка не имеет локального идентификатора.')
      store.put({ ...point, batchId, payloadSha256 })
    })
    await transactionDone(transaction)
  } finally {
    database.close()
  }
}

/** Assigns one durable UUID and payload digest to the oldest unconfirmed GPS batch. */
export async function prepareGpsBatch(queueKey: string, limit = 200): Promise<PreparedGpsBatch | null> {
  const queued = await queuedUploadableGpsPoints(queueKey, limit)
  if (!queued.length) return null
  const existingBatchId = queued[0].batchId
  const points = existingBatchId
    ? queued.filter(point => point.batchId === existingBatchId)
    : queued.filter(point => !point.batchId)
  if (!points.length) throw new Error('GPS-буфер содержит повреждённую метаинформацию пакета.')
  const batchId = existingBatchId || createGpsBatchId()
  const payloadSha256 = await gpsPayloadSha256(points.map(payloadPoint))
  const storedHashes = new Set(points.map(point => point.payloadSha256).filter(Boolean))
  if (storedHashes.size > 1 || storedHashes.size === 1 && !storedHashes.has(payloadSha256)) {
    throw new Error('Содержимое ранее подготовленного GPS-пакета изменилось. Точки сохранены для ручной диагностики.')
  }
  if (!existingBatchId || storedHashes.size === 0) await persistBatchMetadata(points, batchId, payloadSha256)
  return { batchId, payloadSha256, points: points.map(point => ({ ...point, batchId, payloadSha256 })) }
}

export const gpsPointPayload = payloadPoint
