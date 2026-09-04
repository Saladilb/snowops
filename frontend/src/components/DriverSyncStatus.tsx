import { formatDate } from '../format'
import { MAX_GPS_QUEUE_POINTS } from '../gpsQueue'

function queueAgeMinutes(oldestRecordedAt?: string): number | null {
  if (!oldestRecordedAt) return null
  const timestamp = Date.parse(oldestRecordedAt)
  return Number.isFinite(timestamp) ? Math.max(0, Math.floor((Date.now() - timestamp) / 60_000)) : null
}

export function DriverSyncStatus({
  timezone,
  lastLocalGpsAt,
  oldestLocalGpsAt,
  lastServerGpsAt,
  storageFreeBytes,
  storagePersistent,
  gpsBuffered,
  mediaBuffered,
  mediaBufferedBytes,
  online,
  busy,
  onSync,
}: {
  timezone?: string
  lastLocalGpsAt?: string
  oldestLocalGpsAt?: string
  lastServerGpsAt?: string
  storageFreeBytes?: number
  storagePersistent?: boolean
  gpsBuffered: number
  mediaBuffered: number
  mediaBufferedBytes: number
  online: boolean
  busy: boolean
  onSync: () => void
}) {
  const storageFreeMb = storageFreeBytes == null ? null : Math.round(storageFreeBytes / 1024 / 1024)
  const ageMinutes = queueAgeMinutes(oldestLocalGpsAt)
  const queuePercent = Math.min(100, Math.round(gpsBuffered / MAX_GPS_QUEUE_POINTS * 100))
  const pending = gpsBuffered > 0 || mediaBuffered > 0
  return <div className="driver-sync-wrap">
    <div className="driver-sync-status" aria-label="Состояние синхронизации">
      <div><small>Последняя точка на телефоне</small><strong>{formatDate(lastLocalGpsAt, timezone)}</strong></div>
      <div><small>Последняя точка на сервере</small><strong>{formatDate(lastServerGpsAt, timezone)}</strong></div>
      <div><small>GPS в очереди</small><strong>{gpsBuffered} · {queuePercent}% лимита{ageMinutes == null ? '' : ` · старейшей ${ageMinutes} мин`}</strong></div>
      <div><small>Свободно на устройстве</small><strong>{storageFreeMb == null ? 'не определено' : `${storageFreeMb} МБ`}{storagePersistent === true ? ' · защищено' : ''}</strong></div>
      {mediaBuffered > 0 && <div><small>Медиа в очереди</small><strong>{mediaBuffered} · {(mediaBufferedBytes / 1024 / 1024).toFixed(1)} МБ</strong></div>}
    </div>
    {pending && <button type="button" className="button button-ghost driver-sync-button" disabled={!online || busy} onClick={onSync}>
      {online ? 'Синхронизировать сейчас' : 'Ожидание сети'}
    </button>}
  </div>
}
