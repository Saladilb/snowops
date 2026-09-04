import type { DriverLifecycleCommand } from './driverCommandQueue'
import type { DriverSession, WorkStatus } from './types'

const TERMINAL_STATUSES: ReadonlySet<WorkStatus> = new Set(['COMPLETED', 'REVIEWED', 'PUBLISHED', 'CANCELLED'])
const CLOSED_FOR_DRIVER_WRITES: ReadonlySet<WorkStatus> = new Set(['REVIEWED', 'PUBLISHED', 'CANCELLED'])

export function isTerminalDriverStatus(status: WorkStatus): boolean {
  return TERMINAL_STATUSES.has(status)
}

export function isClosedForDriverWrites(status: WorkStatus): boolean {
  return CLOSED_FOR_DRIVER_WRITES.has(status)
}

export function driverCommandSatisfied(command: DriverLifecycleCommand, current: DriverSession): boolean {
  return command.type === 'PAUSE'
    ? current.status === 'PAUSED' || isTerminalDriverStatus(current.status)
    : isTerminalDriverStatus(current.status)
}

export function elapsedSessionMinutes(startedAt?: string, now = Date.now()): number {
  if (!startedAt) return 0
  const started = Date.parse(startedAt)
  if (!Number.isFinite(started)) return 0
  return Math.max(0, Math.floor((now - started) / 60_000))
}
