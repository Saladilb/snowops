import { formatDate } from '../../format'
import type { WorkSession } from '../../types'

export function DriverInputStatusPanel({ session }: { session: WorkSession }) {
  if (!['COMPLETED', 'REVIEWED', 'PUBLISHED'].includes(session.status)) return null
  const open = session.status === 'COMPLETED' && !session.driverInputClosedAt
  const pending = open && !session.driverSyncConfirmedAt
  return <section className={`driver-input-status ${pending ? 'waiting' : 'ready'}`} aria-label="Синхронизация телефона водителя">
    <div><p className="eyebrow">Телефон водителя</p><h2>{session.driverSyncConfirmedAt ? 'Данные синхронизированы' : session.driverInputClosedAt ? 'Приём данных закрыт' : 'Ожидается подтверждение телефона'}</h2></div>
    <dl>
      <dt>GPS в последнем отчёте</dt><dd>{session.driverSyncReportedAt ? session.driverPendingGpsCount : 'нет отчёта'}</dd>
      <dt>Медиа в последнем отчёте</dt><dd>{session.driverSyncReportedAt ? session.driverPendingMediaCount : 'нет отчёта'}</dd>
      <dt>Последний локальный GPS</dt><dd>{formatDate(session.driverLastLocalGpsAt, session.settlementTimezone)}</dd>
      <dt>Окно догрузки</dt><dd>{session.driverInputDeadlineAt ? `до ${formatDate(session.driverInputDeadlineAt, session.settlementTimezone)}` : 'не задано'}</dd>
      <dt>Состояние</dt><dd>{session.driverInputClosedAt
        ? `${formatDate(session.driverInputClosedAt, session.settlementTimezone)}${session.driverInputCloseReason ? ` · ${session.driverInputCloseReason}` : ''}`
        : session.driverSyncConfirmedAt ? `подтверждено ${formatDate(session.driverSyncConfirmedAt, session.settlementTimezone)}` : 'открыто'}</dd>
    </dl>
    {pending && <p className="alert alert-warning">Обычная проверка будет ждать полной синхронизации или окончания окна. Досрочное закрытие возможно только с явной причиной.</p>}
  </section>
}
