import { useCallback } from 'react'
import { post } from '../api'
import { gpsQueueStats } from '../gpsQueue'
import { evidenceQueueStats } from '../mediaQueue'
import type { DriverSession } from '../types'

interface Params {
  queueKey: string
  session: DriverSession | null
  lastLocalGpsAt?: string
  applySession: (session: DriverSession) => void
  updateQueueState: (gps: Awaited<ReturnType<typeof gpsQueueStats>>, media: Awaited<ReturnType<typeof evidenceQueueStats>>) => void
}

/** Reports durable local-queue state without turning the five-second sync loop into repeated writes. */
export function useDriverSyncReporter({ queueKey, session, lastLocalGpsAt, applySession, updateQueueState }: Params) {
  return useCallback(async (finalSync: boolean, candidate?: DriverSession) => {
    const current = candidate || session
    const [gps, media] = await Promise.all([gpsQueueStats(queueKey), evidenceQueueStats(queueKey)])
    updateQueueState(gps, media)
    if (!current || current.status !== 'COMPLETED' || current.driverInputClosedAt || !navigator.onLine) return current
    if (current.driverSyncConfirmedAt && finalSync && gps.count === 0 && media.count === 0) return current
    const updated = await post<DriverSession>('/api/driver/session/sync-status', {
      pendingGpsCount: gps.count,
      pendingMediaCount: media.count,
      lastLocalGpsAt: gps.newestRecordedAt || lastLocalGpsAt || null,
      finalSync: finalSync && gps.count === 0 && media.count === 0,
    })
    applySession(updated)
    return updated
  }, [queueKey, session, lastLocalGpsAt, applySession, updateQueueState])
}
