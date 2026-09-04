export function DriverGpsStatus({ state, accepted, buffered, blocked = 0 }: {
  state: 'idle' | 'waiting' | 'ok' | 'error' | 'offline'
  accepted: number
  buffered: number
  blocked?: number
}) {
  const title = state === 'ok' ? 'GPS работает'
    : state === 'offline' ? 'Нет связи — пишем в буфер'
      : state === 'error' ? 'Проверьте геолокацию' : 'Получаем координаты'
  return <div className={`gps-indicator gps-${state}`} role="status" aria-live="polite"><i /><div><b>{title}</b><small>{accepted} принято · {buffered} в буфере{blocked > 0 ? ` · ${blocked} только для recovery` : ''}</small></div></div>
}
