import { formatDate } from '../format'
import type { DriverLifecycleCommand } from '../driverCommandQueue'

export function DriverPendingCommandPanel({ command, timezone, gpsBuffered, mediaBuffered, busy, online, onRetry }: {
  command: DriverLifecycleCommand
  timezone?: string
  gpsBuffered: number
  mediaBuffered: number
  busy: boolean
  online: boolean
  onRetry: () => void
}) {
  const label = command.type === 'PAUSE' ? 'Пауза' : 'Завершение'
  return <div className="driver-pending-command" role="status" aria-live="polite">
    <b>{label} сохранено на телефоне</b>
    <p>Время команды: {formatDate(command.occurredAt, timezone)}. GPS после этого момента не записывается. Команда будет отправлена только после GPS-буфера.</p>
    <div><span>GPS в очереди: <strong>{gpsBuffered}</strong></span><span>Медиа: <strong>{mediaBuffered}</strong></span><span>Попыток: <strong>{command.attempts}</strong></span></div>
    <button type="button" className="button button-primary" disabled={!online || busy} onClick={onRetry}>Повторить синхронизацию</button>
  </div>
}
