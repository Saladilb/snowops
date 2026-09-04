export type DriverLifecycleCommandType = 'PAUSE' | 'COMPLETE'

export interface DriverLifecycleCommand {
  queueKey: string
  type: DriverLifecycleCommandType
  occurredAt: string
  comment?: string
  createdAt: string
  attempts: number
  deliveryBlockedReason?: string
  deliveryBlockedAt?: string
  recoveryRawPayload?: string
}

export interface DriverCommandStore {
  get(queueKey: string): Promise<DriverLifecycleCommand | undefined>
  put(command: DriverLifecycleCommand): Promise<void>
  delete(queueKey: string): Promise<void>
  all(): Promise<DriverLifecycleCommand[]>
}

export const DRIVER_COMMAND_TTL_MS = 48 * 60 * 60 * 1000

function isStructurallyValidCommand(value: DriverLifecycleCommand | undefined, queueKey: string): value is DriverLifecycleCommand {
  if (!value || value.queueKey !== queueKey || !['PAUSE', 'COMPLETE'].includes(value.type)) return false
  const createdAt = Date.parse(value.createdAt)
  const occurredAt = Date.parse(value.occurredAt)
  return Number.isFinite(createdAt)
    && Number.isFinite(occurredAt)
    && occurredAt >= createdAt - 5 * 60 * 1000
    && Number.isInteger(value.attempts)
    && value.attempts >= 0
}

function isValidCommand(value: DriverLifecycleCommand | undefined, queueKey: string, now: number): value is DriverLifecycleCommand {
  if (!isStructurallyValidCommand(value, queueKey) || value.deliveryBlockedReason) return false
  return now - Date.parse(value.createdAt) <= DRIVER_COMMAND_TTL_MS
}

export function createDriverCommandQueue(store: DriverCommandStore, clock: () => number = Date.now) {
  const recoveryRead = async (queueKey: string): Promise<DriverLifecycleCommand | null> => {
    const value = await store.get(queueKey)
    if (!value) return null
    if (!isStructurallyValidCommand(value, queueKey)) {
      const now = new Date(clock()).toISOString()
      const preserved: DriverLifecycleCommand = {
        queueKey,
        type: 'COMPLETE',
        occurredAt: now,
        createdAt: now,
        attempts: 0,
        deliveryBlockedReason: 'LOCAL_COMMAND_CORRUPTED',
        deliveryBlockedAt: now,
        recoveryRawPayload: JSON.stringify(value),
      }
      await store.put(preserved)
      return preserved
    }
    return value
  }

  const read = async (queueKey: string): Promise<DriverLifecycleCommand | null> => {
    const value = await recoveryRead(queueKey)
    if (!value) return null
    if (isValidCommand(value, queueKey, clock())) return value
    if (!value.deliveryBlockedReason) {
      await store.put({
        ...value,
        deliveryBlockedReason: 'LOCAL_RETENTION_EXPIRED',
        deliveryBlockedAt: new Date(clock()).toISOString(),
      })
    }
    return null
  }

  const enqueue = async (command: Omit<DriverLifecycleCommand, 'createdAt' | 'attempts'>): Promise<DriverLifecycleCommand> => {
    const existing = await read(command.queueKey)
    if (existing?.type === 'COMPLETE') return existing
    const retained = existing ? null : await recoveryRead(command.queueKey)
    if (retained?.deliveryBlockedReason) {
      throw new Error('На телефоне сохранена недоставленная команда. Скачайте recovery-пакет и разберите её с ответственным перед созданием новой команды.')
    }
    const value: DriverLifecycleCommand = {
      ...command,
      createdAt: new Date(clock()).toISOString(),
      attempts: 0,
    }
    await store.put(value)
    return value
  }

  const markAttempt = async (command: DriverLifecycleCommand): Promise<DriverLifecycleCommand> => {
    const value = { ...command, attempts: command.attempts + 1 }
    await store.put(value)
    return value
  }

  const prune = async (): Promise<number> => {
    let marked = 0
    for (const command of await store.all()) {
      if (!isStructurallyValidCommand(command, command.queueKey)) {
        const now = new Date(clock()).toISOString()
        await store.put({
          queueKey: command.queueKey,
          type: 'COMPLETE',
          occurredAt: now,
          createdAt: now,
          attempts: 0,
          deliveryBlockedReason: 'LOCAL_COMMAND_CORRUPTED',
          deliveryBlockedAt: now,
          recoveryRawPayload: JSON.stringify(command),
        })
        marked += 1
        continue
      }
      if (!isValidCommand(command, command.queueKey, clock()) && !command.deliveryBlockedReason) {
        await store.put({
          ...command,
          deliveryBlockedReason: 'LOCAL_RETENTION_EXPIRED',
          deliveryBlockedAt: new Date(clock()).toISOString(),
        })
        marked += 1
      }
    }
    return marked
  }

  return { read, recoveryRead, enqueue, markAttempt, remove: (queueKey: string) => store.delete(queueKey), prune }
}

export { isValidCommand }
