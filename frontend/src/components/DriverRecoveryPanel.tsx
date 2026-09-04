import { DriverSyncStatus } from './DriverSyncStatus'
import { formatDate } from '../format'
import type { DriverSession } from '../types'
import type { RecoveryExportReceipt } from '../driverRecovery'

interface Props {
  session: DriverSession
  gpsBuffered: number
  mediaBuffered: number
  mediaBufferedBytes: number
  gpsBlocked: number
  mediaBlocked: number
  hasRecoveryCommand: boolean
  lastLocalGpsAt?: string
  oldestLocalGpsAt?: string
  lastServerGpsAt?: string
  storageFreeBytes?: number
  storagePersistent?: boolean
  online: boolean
  busy: string
  onSync: () => void
  onExport: () => void
  onDelete: () => void
  recoveryExported: boolean
  recoveryReceipt: RecoveryExportReceipt | null
  onConfirmSaved: () => void
}

export function DriverRecoveryPanel({
  session,
  gpsBuffered,
  mediaBuffered,
  mediaBufferedBytes,
  gpsBlocked,
  mediaBlocked,
  hasRecoveryCommand,
  lastLocalGpsAt,
  oldestLocalGpsAt,
  lastServerGpsAt,
  storageFreeBytes,
  storagePersistent,
  online,
  busy,
  onSync,
  onExport,
  onDelete,
  recoveryExported,
  recoveryReceipt,
  onConfirmSaved,
}: Props) {
  const localPending = gpsBuffered > 0 || mediaBuffered > 0 || hasRecoveryCommand
  const deadlineOpen = !session.driverInputDeadlineAt || Date.parse(session.driverInputDeadlineAt) > Date.now()
  const serverOpen = session.status === 'COMPLETED' && !session.driverInputClosedAt && deadlineOpen

  return <div className="driver-recovery-panel">
    {session.driverSyncConfirmedAt && <p className="alert alert-success">
      Сервер подтвердил полную синхронизацию телефона и закрыл приём данных: {formatDate(session.driverSyncConfirmedAt, session.settlementTimezone)}.
    </p>}
    {!session.driverSyncConfirmedAt && session.driverInputDeadlineAt && serverOpen && <p className="note-box">
      Данные можно догрузить до {formatDate(session.driverInputDeadlineAt, session.settlementTimezone)}. Проверка ответственным будет ждать синхронизацию либо явное принудительное закрытие.
    </p>}
    {!session.driverInputClosedAt && session.status === 'COMPLETED' && !deadlineOpen && <p className="alert alert-warning">
      Окно автоматической догрузки истекло. Данные сохранены локально; скачайте recovery-пакет для ручного разбора.
    </p>}
    {session.driverInputClosedAt && session.driverInputCloseReason !== 'DRIVER_SYNC_CONFIRMED' && <p className="alert alert-warning">
      Приём данных закрыт {formatDate(session.driverInputClosedAt, session.settlementTimezone)}
      {session.driverInputCloseReason ? `: ${session.driverInputCloseReason}` : '.'}
    </p>}
    {session.driverSyncReportedAt && <p className="note-box">
      Последний отчёт телефона серверу: GPS — {session.driverPendingGpsCount}, медиа — {session.driverPendingMediaCount}; {formatDate(session.driverSyncReportedAt, session.settlementTimezone)}.
    </p>}
    {!session.driverSyncReportedAt && serverOpen && <p className="note-box">Телефон ещё не прислал серверу состояние локальных очередей.</p>}
    {localPending && <>
      <p className="alert alert-warning">
        На этом телефоне остались локальные данные: GPS — {gpsBuffered}, медиа — {mediaBuffered}{hasRecoveryCommand ? ', команда жизненного цикла — 1' : ''}. Они не удаляются автоматически.
      </p>
      {(gpsBlocked > 0 || mediaBlocked > 0) && <p className="alert alert-warning">
        Автоматическая отправка заблокирована для части recovery-данных: GPS — {gpsBlocked}, медиа — {mediaBlocked}. Они доступны в recovery-пакете до явного удаления.
      </p>}
      {serverOpen && <DriverSyncStatus timezone={session.settlementTimezone} lastLocalGpsAt={lastLocalGpsAt}
        oldestLocalGpsAt={oldestLocalGpsAt} lastServerGpsAt={lastServerGpsAt || session.lastGpsAt}
        storageFreeBytes={storageFreeBytes} storagePersistent={storagePersistent} gpsBuffered={gpsBuffered}
        mediaBuffered={mediaBuffered} mediaBufferedBytes={mediaBufferedBytes} online={online}
        busy={busy === 'sync'} onSync={onSync} />}
      <div className="driver-actions driver-recovery-actions">
        <button className="button button-ghost" onClick={onExport} disabled={!!busy}>Скачать recovery-пакет</button>
        <button className="button button-danger" onClick={onDelete} disabled={!!busy || !recoveryExported}>Удалить данные с телефона</button>
      </div>
      {recoveryReceipt && <div className="recovery-receipt"><b>{recoveryReceipt.filename}</b><small>Размер: {Math.ceil(recoveryReceipt.sizeBytes / 1024)} КБ · payload SHA-256: <code>{recoveryReceipt.payloadSha256}</code></small>{recoveryReceipt.storageConfirmation === 'DOWNLOAD_INITIATED' && !recoveryExported && <label><input type="checkbox" onChange={event => { if (event.target.checked) onConfirmSaved() }} /> Я проверил, что файл появился в загрузках и его размер совпадает</label>}</div>}
      <p className="muted">Recovery-пакет содержит точный маршрут и возможные фото/видео. Подпись подтверждает сессию, но не аппаратную достоверность GPS. Передавайте файл только ответственному.</p>
      {!recoveryExported && <p className="muted">Удаление заблокировано, пока recovery-пакет не сохранён на этом устройстве.</p>}
      {!serverOpen && <p className="muted">Сервер уже не принимает эти данные. Перед удалением сохраните recovery-пакет и передайте его ответственному.</p>}
    </>}
    {!hasRecoveryCommand && !localPending && !session.driverSyncConfirmedAt && serverOpen && <p className="muted">
      Локальная очередь пуста. Нажмите синхронизацию, чтобы сервер зафиксировал окончательное подтверждение телефона.
    </p>}
    {!hasRecoveryCommand && !localPending && serverOpen && <div className="driver-actions">
      <button className="button button-primary" onClick={onSync} disabled={!!busy || !online}>Подтвердить синхронизацию</button>
    </div>}
  </div>
}
