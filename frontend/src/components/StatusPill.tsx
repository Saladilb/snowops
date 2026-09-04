import { statusLabel } from '../format'

export function StatusPill({ status, pulse = false }: { status: string; pulse?: boolean }) {
  return <span className={`status-pill status-${status.toLowerCase()} ${pulse ? 'is-pulsing' : ''}`}>
    <i />{statusLabel[status] || status}
  </span>
}

