import { useEffect, useState } from 'react'
import { clearDriverRecovery, exportDriverRecovery, type RecoveryExportReceipt } from '../driverRecovery'
import { readDriverCommand, readDriverRecoveryCommand, removeDriverCommand, type DriverLifecycleCommand } from '../driverCommandQueue'
import { gpsQueueStats } from '../gpsQueue'
import { evidenceQueueStats } from '../mediaQueue'
import { isTerminalDriverStatus } from '../driverSessionCore'
import type { DriverSession } from '../types'

interface Params {
  session: DriverSession | null
  queueKey: string
  setBusy: (value: string) => void
  setMessage: (value: string) => void
  setPendingCommand: (value: DriverLifecycleCommand | null) => void
  stopTrackingLocally: () => void
  flush: (cutoffAt?: string) => Promise<boolean>
  flushEvidence: () => Promise<unknown>
  flushPendingCommand: (candidate?: DriverLifecycleCommand) => Promise<boolean>
  reportSyncState: (finalSync: boolean, candidate?: DriverSession) => Promise<DriverSession | null | undefined>
  refreshQueueStatus: () => Promise<unknown>
}

export function useDriverTerminalRecovery({
  session,
  queueKey,
  setBusy,
  setMessage,
  setPendingCommand,
  stopTrackingLocally,
  flush,
  flushEvidence,
  flushPendingCommand,
  reportSyncState,
  refreshQueueStatus,
}: Params) {
  const receiptKey = `snowops-recovery-receipt:${queueKey}`
  const [recoveryReceipt, setRecoveryReceipt] = useState<RecoveryExportReceipt | null>(() => {
    try { return JSON.parse(localStorage.getItem(receiptKey) || 'null') as RecoveryExportReceipt | null } catch { return null }
  })
  const [manualSaveConfirmed, setManualSaveConfirmed] = useState(() => recoveryReceipt?.storageConfirmation === 'FILE_SYSTEM_CONFIRMED')
  const recoveryExported = !!recoveryReceipt && (recoveryReceipt.storageConfirmation === 'FILE_SYSTEM_CONFIRMED' || recoveryReceipt.storageConfirmation === 'USER_CONFIRMED_DOWNLOAD' || manualSaveConfirmed)
  useEffect(() => {
    if (!session || !isTerminalDriverStatus(session.status)) return
    const deadlineOpen = !session.driverInputDeadlineAt || Date.parse(session.driverInputDeadlineAt) > Date.now()
    stopTrackingLocally()
    void (async () => {
      if (session.status === 'COMPLETED' && !session.driverInputClosedAt && deadlineOpen) {
        const command = await readDriverCommand(queueKey)
        if (command) await flushPendingCommand(command)
        else {
          await flush(session.endedAt)
          await flushEvidence()
          await reportSyncState(true, session)
        }
      }
      const [gps, media, recoveryCommand] = await Promise.all([
        gpsQueueStats(queueKey), evidenceQueueStats(queueKey), readDriverRecoveryCommand(queueKey),
      ])
      await refreshQueueStatus()
      if (gps.count === 0 && media.count === 0 && !recoveryCommand) {
        await removeDriverCommand(queueKey)
        setPendingCommand(null)
      } else if (session.driverInputClosedAt || session.status !== 'COMPLETED' || !deadlineOpen) {
        setMessage('На телефоне остались данные, которые сервер уже не принимает. Скачайте recovery-пакет перед очисткой браузера.')
      }
    })().catch(caught => {
      setMessage(caught instanceof Error ? caught.message : 'Не удалось проверить локальные данные выезда')
    })
  }, [session, queueKey, flush, flushEvidence, flushPendingCommand, reportSyncState, refreshQueueStatus, setMessage, setPendingCommand, stopTrackingLocally])

  const synchronizeNow = async () => {
    setBusy('sync')
    setMessage('')
    try {
      const deadlineOpen = !session?.driverInputDeadlineAt || Date.parse(session.driverInputDeadlineAt) > Date.now()
      if (session?.driverInputClosedAt || (session?.status === 'COMPLETED' && !deadlineOpen)
        || (session && !['ACTIVE', 'PAUSED', 'COMPLETED'].includes(session.status))) {
        await refreshQueueStatus()
        setMessage(session?.status === 'COMPLETED' && !deadlineOpen
          ? 'Окно автоматической догрузки истекло. Скачайте recovery-пакет и передайте его ответственному.'
          : 'Ввод по выезду уже закрыт. Скачайте recovery-пакет, если на телефоне остались данные.')
        return
      }
      const command = await readDriverCommand(queueKey)
      if (command) await flushPendingCommand(command)
      else {
        await flush(session?.endedAt)
        await flushEvidence()
        if (session?.status === 'COMPLETED') await reportSyncState(true, session)
        await refreshQueueStatus()
      }
    } catch (caught) {
      setMessage(caught instanceof Error ? caught.message : 'Не удалось синхронизировать данные')
    } finally {
      setBusy('')
    }
  }

  const downloadRecovery = async () => {
    if (!session) return
    setBusy('recovery')
    setMessage('')
    try {
      const receipt = await exportDriverRecovery(queueKey, session)
      setRecoveryReceipt(receipt)
      setManualSaveConfirmed(receipt.storageConfirmation === 'FILE_SYSTEM_CONFIRMED')
      if (receipt.storageConfirmation === 'FILE_SYSTEM_CONFIRMED') localStorage.setItem(receiptKey, JSON.stringify(receipt))
      setMessage(receipt.storageConfirmation === 'FILE_SYSTEM_CONFIRMED'
        ? 'Recovery-пакет полностью записан в выбранный файл. Перед удалением передайте его ответственному.'
        : 'Загрузка recovery-пакета запущена. Проверьте файл в загрузках, размер и контрольную сумму, затем подтвердите сохранение.')
    } catch (caught) {
      setMessage(caught instanceof Error ? caught.message : 'Не удалось сохранить recovery-пакет')
    } finally {
      setBusy('')
    }
  }

  const deleteRecovery = async () => {
    if (!recoveryExported) {
      setMessage('Сначала скачайте recovery-пакет. Удаление без сохранённой копии заблокировано.')
      return
    }
    if (!window.confirm('Удалить все локальные GPS-точки, медиа и незавершённую команду этого выезда? Восстановить их будет невозможно.')) return
    setBusy('delete-recovery')
    setMessage('')
    try {
      await clearDriverRecovery(queueKey)
      setPendingCommand(null)
      setRecoveryReceipt(null)
      setManualSaveConfirmed(false)
      localStorage.removeItem(receiptKey)
      await refreshQueueStatus()
      setMessage('Локальные данные этого выезда удалены с телефона.')
    } catch (caught) {
      setMessage(caught instanceof Error ? caught.message : 'Не удалось удалить локальные данные')
    } finally {
      setBusy('')
    }
  }

  const confirmRecoverySaved = () => {
    if (!recoveryReceipt) return
    const confirmed = { ...recoveryReceipt, storageConfirmation: 'USER_CONFIRMED_DOWNLOAD' as const }
    setRecoveryReceipt(confirmed)
    setManualSaveConfirmed(true)
    localStorage.setItem(receiptKey, JSON.stringify(confirmed))
    setMessage('Сохранение recovery-пакета подтверждено пользователем. Сверьте размер и SHA-256 перед удалением локальных данных.')
  }

  return { synchronizeNow, downloadRecovery, deleteRecovery, recoveryExported, recoveryReceipt, confirmRecoverySaved }
}
