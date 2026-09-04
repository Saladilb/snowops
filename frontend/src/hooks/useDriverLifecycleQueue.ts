import { useCallback, useRef, type MutableRefObject } from 'react'
import { ApiError, api, post } from '../api'
import {
  enqueueDriverCommand,
  markDriverCommandAttempt,
  readDriverCommand,
  removeDriverCommand,
  type DriverLifecycleCommand,
  type DriverLifecycleCommandType,
} from '../driverCommandQueue'
import { driverCommandSatisfied } from '../driverSessionCore'
import type { DriverSession } from '../types'

type DriverGpsState = 'idle' | 'waiting' | 'ok' | 'error' | 'offline'

interface Params {
  queueKey: string
  driverComment: string
  mediaBuffered: number
  gpsWriteChain: MutableRefObject<Promise<void>>
  stopTrackingLocally: () => void
  flush: (cutoffAt?: string) => Promise<boolean>
  flushEvidence: () => Promise<unknown>
  applySession: (session: DriverSession) => void
  refreshQueueStatus: () => Promise<unknown>
  reportSyncState: (finalSync: boolean, candidate?: DriverSession) => Promise<DriverSession | null | undefined>
  setPendingCommand: (command: DriverLifecycleCommand | null) => void
  setGpsState: (state: DriverGpsState) => void
  setMessage: (message: string) => void
}

/** Durable pause/complete commands: GPS is flushed first and conflicts never destroy recovery data. */
export function useDriverLifecycleQueue({
  queueKey,
  driverComment,
  mediaBuffered,
  gpsWriteChain,
  stopTrackingLocally,
  flush,
  flushEvidence,
  applySession,
  refreshQueueStatus,
  reportSyncState,
  setPendingCommand,
  setGpsState,
  setMessage,
}: Params) {
  const flushBusy = useRef(false)

  const flushPendingCommand = useCallback(async (candidate?: DriverLifecycleCommand): Promise<boolean> => {
    const command = candidate || await readDriverCommand(queueKey)
    if (!command || flushBusy.current || !navigator.onLine) return false
    flushBusy.current = true
    try {
      const gpsReady = await flush(command.occurredAt)
      if (!gpsReady) {
        setMessage(`${command.type === 'PAUSE' ? 'Пауза' : 'Завершение'} сохранено на телефоне. Сначала будет отправлен GPS-буфер.`)
        return false
      }
      await flushEvidence()
      const updated = command.type === 'PAUSE'
        ? await post<DriverSession>('/api/driver/session/pause', { pausedAt: command.occurredAt })
        : await post<DriverSession>('/api/driver/session/complete', { comment: command.comment || null, completedAt: command.occurredAt })
      await removeDriverCommand(queueKey)
      setPendingCommand(null)
      applySession(updated)
      await refreshQueueStatus()
      if (command.type === 'COMPLETE') await reportSyncState(true, updated)
      setMessage(command.type === 'PAUSE'
        ? 'Пауза подтверждена сервером. Время после нажатия не включено в расчёт.'
        : updated.mediaCaptureEnabled && mediaBuffered > 0
          ? 'Выезд завершён. GPS подтверждён; оставшиеся медиа будут отправлены отдельно.'
          : 'Выезд завершён и подтверждён сервером.')
      return true
    } catch (caught) {
      const attempted = await markDriverCommandAttempt(command)
      setPendingCommand(attempted)
      if (caught instanceof ApiError && [409, 410].includes(caught.status)) {
        try {
          const current = await api<DriverSession>('/api/driver/session')
          applySession(current)
          if (driverCommandSatisfied(command, current)) {
            await removeDriverCommand(queueKey)
            setPendingCommand(null)
            // The server may have moved the session forward while this phone was offline.
            // Retain GPS/media until acknowledgement, recovery export, or explicit deletion.
            await refreshQueueStatus()
            return true
          }
        } catch { /* retain the durable command */ }
      }
      setMessage(caught instanceof Error
        ? `${caught.message}. Команда сохранена и будет повторена после восстановления связи.`
        : 'Команда сохранена на телефоне и будет повторена после восстановления связи.')
      return false
    } finally {
      flushBusy.current = false
    }
  }, [queueKey, flush, flushEvidence, applySession, refreshQueueStatus, reportSyncState, mediaBuffered, setPendingCommand, setMessage])

  const queueLifecycleCommand = useCallback(async (type: DriverLifecycleCommandType) => {
    const occurredAt = new Date().toISOString()
    const command = await enqueueDriverCommand({
      queueKey,
      type,
      occurredAt,
      comment: type === 'COMPLETE' ? driverComment.trim() || undefined : undefined,
    })
    setPendingCommand(command)
    stopTrackingLocally()
    await gpsWriteChain.current.catch(() => undefined)
    setGpsState(navigator.onLine ? 'waiting' : 'offline')
    setMessage(type === 'PAUSE'
      ? 'Пауза зафиксирована на телефоне. SnowOps отправит накопленный GPS и подтвердит паузу сервером.'
      : 'Завершение зафиксировано на телефоне. SnowOps отправит накопленный GPS и затем подтвердит завершение сервером.')
    if (navigator.onLine) await flushPendingCommand(command)
  }, [queueKey, driverComment, stopTrackingLocally, flushPendingCommand, gpsWriteChain, setPendingCommand, setGpsState, setMessage])

  return { flushPendingCommand, queueLifecycleCommand }
}
