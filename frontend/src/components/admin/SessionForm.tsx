import { type FormEvent, useState } from 'react'
import { post } from '../../api'
import { formatDate, statusLabel } from '../../format'
import type { BillingMode, SessionMode, CleaningPlan, Contractor, Settlement, Vehicle, WeatherEvent, WorkOperation, WorkSession } from '../../types'

const mediaFeatureEnabled = import.meta.env.VITE_ENABLE_MEDIA_CAPTURE === 'true'

export function SessionForm({ settlement, contractors, vehicles, weather, plans, operations = [], initialOperationId = '', correctiveParentSessionId, onCreated }: {
  settlement: Settlement; contractors: Contractor[]; vehicles: Vehicle[]; weather: WeatherEvent[]; plans: CleaningPlan[]; operations?: WorkOperation[]; initialOperationId?: string; correctiveParentSessionId?: string; onCreated: (session: WorkSession) => void
}) {
  const initialOperation = operations.find(item => item.id === initialOperationId)
  const [reason, setReason] = useState(correctiveParentSessionId ? `Корректирующий проход: ${initialOperation?.reason || 'устранить замечания после проверки'}` : 'Снегопад: очистить въезд, главную и жилые улицы')
  const [sessionMode, setSessionMode] = useState<SessionMode>('REAL')
  const [rate, setRate] = useState(contractors[0]?.defaultHourlyRateRub || 3000)
  const [billingMode, setBillingMode] = useState<BillingMode>('HOURLY')
  const [fixedFee, setFixedFee] = useState(0)
  const [roundingMinutes, setRoundingMinutes] = useState(0)
  const [contractorId, setContractorId] = useState(contractors[0]?.id || '')
  const [vehicleId, setVehicleId] = useState(vehicles[0]?.id || '')
  const [weatherEventId, setWeatherEventId] = useState(initialOperation?.weatherEventId || weather[0]?.id || '')
  const [operationId, setOperationId] = useState(initialOperationId)
  const [cleaningPlanId, setCleaningPlanId] = useState(plans[0]?.id || '')
  const [driverName, setDriverName] = useState('Водитель')
  const [mediaCaptureEnabled, setMediaCaptureEnabled] = useState(false)
  const [videoCaptureEnabled, setVideoCaptureEnabled] = useState(false)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const submit = async (event: FormEvent) => {
    event.preventDefault(); setBusy(true); setMessage('')
    try {
      const result = await post<WorkSession>(`/api/settlements/${settlement.id}/work-sessions`, {
        settlementId: settlement.id, operationId: operationId || null, correctiveParentSessionId: correctiveParentSessionId || null, weatherEventId: weatherEventId || null, cleaningPlanId: cleaningPlanId || null,
        contractorId: contractorId || null, vehicleId: vehicleId || null, driverName, reason, sessionMode,
        hourlyRateRub: rate, minBillableMinutes: contractors.find(item => item.id === contractorId)?.minBillableMinutes || 0,
        billingMode, fixedFeeRub: fixedFee, roundingMinutes,
        plannedComment: 'Следовать зимнему плану и фиксировать препятствия в комментарии.',
        publicComment: 'Техника готовится к выезду.',
        mediaCaptureEnabled, photoIntervalSeconds: 60,
        videoCaptureEnabled: mediaCaptureEnabled && videoCaptureEnabled, videoClipSeconds: 10, videoIntervalSeconds: 60,
      })
      onCreated(result)
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось создать выезд') }
    finally { setBusy(false) }
  }
  return <form className="panel inline-form" onSubmit={submit}>
    <div><p className="eyebrow">{correctiveParentSessionId ? 'Корректирующий выезд' : 'Новый выезд'}</p><h2>{correctiveParentSessionId ? 'Устранить замечания по завершённой работе' : 'Зафиксировать решение'}</h2></div>
    {correctiveParentSessionId && <div className="alert alert-info field-wide">Новый выезд будет связан с исходным выездом и останется частью той же операции. Опубликованную или отменённую операцию корректировать нельзя.</div>}
    <label className="field-wide">Причина<input value={reason} onChange={event => setReason(event.target.value)} /></label>
    <label>Режим выезда<select value={sessionMode} onChange={event => setSessionMode(event.target.value as SessionMode)}><option value="REAL">Рабочий</option><option value="TEST">Тестовый</option></select></label>
    <label>Общая операция<select value={operationId} disabled={Boolean(correctiveParentSessionId)} onChange={event => {
      const value = event.target.value
      setOperationId(value)
      const operation = operations.find(item => item.id === value)
      if (operation?.weatherEventId) setWeatherEventId(operation.weatherEventId)
    }}><option value="">Новая операция активного сезона</option>{operations.filter(item => item.status === 'PLANNED' || item.status === 'ACTIVE' || item.id === initialOperationId).map(item => <option key={item.id} value={item.id}>{item.reason}</option>)}</select><small>Если операция не выбрана, сервер создаст новую внутри активного сезона. Выезды вне сезона запрещены.</small></label>
    <label>Погодное событие<select value={weatherEventId} onChange={event => setWeatherEventId(event.target.value)}><option value="">Ручное решение</option>{weather.map(item => <option key={item.id} value={item.id}>{statusLabel[item.type] || item.type} · {formatDate(item.startedAt, settlement.timezone)}</option>)}</select></label>
    <label>План уборки<select value={cleaningPlanId} onChange={event => setCleaningPlanId(event.target.value)}><option value="">Все зимние дороги</option>{plans.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}</select></label>
    <label>Подрядчик<select value={contractorId} onChange={event => { const value = event.target.value; setContractorId(value); const contractor = contractors.find(item => item.id === value); if (contractor) setRate(contractor.defaultHourlyRateRub) }}><option value="">Не назначен</option>{contractors.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}</select></label>
    <label>Техника<select value={vehicleId} onChange={event => setVehicleId(event.target.value)}><option value="">Не назначена</option>{vehicles.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}</select></label>
    <label>Водитель<input value={driverName} onChange={event => setDriverName(event.target.value)} /></label>
    <label>Режим оплаты<select value={billingMode} onChange={event => setBillingMode(event.target.value as BillingMode)}><option value="HOURLY">По часам</option><option value="FIXED">Фикс за выезд</option><option value="HOURLY_WITH_FIXED_FEE">Фикс + часы</option></select></label>
    <label>Ставка, ₽/час<input type="number" min="0" value={rate} onChange={event => setRate(Number(event.target.value))} disabled={billingMode === 'FIXED'} /></label>
    <label>Фикс, ₽<input type="number" min="0" value={fixedFee} onChange={event => setFixedFee(Number(event.target.value))} disabled={billingMode === 'HOURLY'} /></label>
    <label>Округление минут<input type="number" min="0" max="1440" value={roundingMinutes} onChange={event => setRoundingMinutes(Number(event.target.value))} /></label>
    {mediaFeatureEnabled ? <>
      <label className="check-field"><input type="checkbox" checked={mediaCaptureEnabled} onChange={event => setMediaCaptureEnabled(event.target.checked)} /><span>Автофото раз в 60 секунд (премиум/пилот)</span></label>
      <label className="check-field"><input type="checkbox" checked={videoCaptureEnabled} disabled={!mediaCaptureEnabled} onChange={event => setVideoCaptureEnabled(event.target.checked)} /><span>Видеоклип 10 секунд раз в минуту</span></label>
    </> : <div className="alert alert-info field-wide">Безопасный пилотный режим: автофото и видео скрыты, выезд работает через GPS, паузы, покрытие дорог и финансовый отчёт.</div>}
    {message && <div className="alert alert-error">{message}</div>}
    <button className="button button-primary" disabled={busy}>{busy ? 'Создаём…' : 'Создать и получить ссылку'}</button>
  </form>
}
