import { formatDate } from '../format'
import type { DriverSession } from '../types'

export function DriverConsentPanel({ session, name, accepted, onName, onAccepted }: {
  session: DriverSession
  name: string
  accepted: boolean
  onName: (value: string) => void
  onAccepted: (value: boolean) => void
}) {
  return <div className="media-consent driver-consent"><b>Согласие на рабочую геолокацию</b><p>{session.driverConsentText}</p>
    {session.driverConsentAcceptedAt
      ? <small>Подтверждено: {session.driverConsentName || 'водитель'} · {formatDate(session.driverConsentAcceptedAt, session.settlementTimezone)}</small>
      : <div className="driver-consent-form">
        <label>Имя водителя<input value={name} onChange={event => onName(event.target.value)} placeholder="Например: Иван" /></label>
        <label className="consent-checkbox"><input type="checkbox" checked={accepted} onChange={event => onAccepted(event.target.checked)} /> Подтверждаю фиксацию геолокации только во время этого выезда</label>
      </div>}
  </div>
}
