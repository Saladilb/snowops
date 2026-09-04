import { useCallback, useRef } from 'react'
import { ApiError, post } from '../api'
import { storedLastLocalGpsAt } from '../driverStorage'
import {
  gpsPointPayload,
  gpsQueueStats,
  markGpsPointsBlocked,
  prepareGpsBatch,
  queuedUploadableGpsPoints,
  removeGpsPoints,
} from '../gpsQueue'
import { verifyGpsBatchReceipt, type GpsBatchReceipt } from '../gpsBatchCore'

type GpsState = 'idle' | 'waiting' | 'ok' | 'error' | 'offline'

interface DriverGpsFlushOptions {
  queueKey: string
  load: () => Promise<void>
  setGpsState: (value: GpsState) => void
  setMessage: (value: string) => void
  setBuffered: (value: number) => void
  setLastLocalGpsAt: (value: string | undefined) => void
  setOldestLocalGpsAt: (value: string | undefined) => void
}

export function useDriverGpsFlush({
  queueKey,
  load,
  setGpsState,
  setMessage,
  setBuffered,
  setLastLocalGpsAt,
  setOldestLocalGpsAt,
}: DriverGpsFlushOptions) {
  const busy = useRef(false)

  return useCallback(async (cutoffAt?: string): Promise<boolean> => {
    if (busy.current) return false
    if (!navigator.onLine) {
      setGpsState('offline')
      return false
    }
    busy.current = true
    let uploaded = false
    try {
      while (navigator.onLine) {
        const queued = await queuedUploadableGpsPoints(queueKey, 200)
        if (!queued.length) break
        const cutoffMs = cutoffAt ? Date.parse(cutoffAt) : Number.POSITIVE_INFINITY
        // Never mutate a prepared batch: the server may already have committed it while the response was lost.
        if (!queued[0]?.batchId) {
          const discarded = queued.filter(point => {
            const recordedAt = Date.parse(point.recordedAt)
            return !Number.isFinite(recordedAt) || recordedAt > cutoffMs
          })
          if (discarded.length) {
            await markGpsPointsBlocked(discarded, 'OUTSIDE_SESSION_WINDOW')
            setMessage(`${discarded.length} некорректных или поздних GPS-точек сохранены в recovery-пакете и не отправляются автоматически.`)
            continue
          }
        }
        const batch = await prepareGpsBatch(queueKey, 200)
        if (!batch) break
        try {
          const receipt = await post<GpsBatchReceipt>('/api/driver/session/gps', {
            points: batch.points.map(gpsPointPayload),
            clientBatchId: batch.batchId,
            payloadSha256: batch.payloadSha256,
          })
          if (!verifyGpsBatchReceipt(receipt, batch.batchId, batch.payloadSha256, batch.points.length)) {
            throw new Error('Сервер не подтвердил идентификатор и контрольную сумму GPS-пакета')
          }
          await removeGpsPoints(batch.points.flatMap(point => point.id == null ? [] : [point.id]))
          uploaded = true
        } catch (caught) {
          if (caught instanceof ApiError && [400, 409, 410, 413, 422].includes(caught.status)) {
            await markGpsPointsBlocked(batch.points, `SERVER_REJECTED_${caught.status}: ${caught.message}`)
            setMessage('GPS-пакет отклонён сервером, но сохранён локально для recovery-экспорта и ручного разбора.')
            if ([409, 410].includes(caught.status)) break
            continue
          }
          throw caught
        }
      }
      const remaining = await gpsQueueStats(queueKey)
      setBuffered(remaining.count)
      setLastLocalGpsAt(remaining.newestRecordedAt || storedLastLocalGpsAt(queueKey))
      setOldestLocalGpsAt(remaining.oldestRecordedAt)
      if (uploaded) {
        setGpsState('ok')
        await load()
      }
      return remaining.count === 0
    } catch (caught) {
      setMessage(caught instanceof Error ? `${caught.message}. GPS остаётся в офлайн-буфере.` : 'GPS-точки сохранены в офлайн-буфере')
      return false
    } finally {
      busy.current = false
    }
  }, [load, queueKey, setBuffered, setGpsState, setLastLocalGpsAt, setMessage, setOldestLocalGpsAt])
}
