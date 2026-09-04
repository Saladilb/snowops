import { type FormEvent, useState } from 'react'
import { post, put } from '../../api'
import { formatDate, statusLabel } from '../../format'
import type { WeatherEvent } from '../../types'

const localDateTime = (value?: string) => {
  const date = value ? new Date(value) : new Date()
  return new Date(date.getTime() - date.getTimezoneOffset() * 60_000).toISOString().slice(0, 16)
}

export function WeatherForm({ settlementId, event, onSaved }: { settlementId: string; event?: WeatherEvent; onSaved: () => Promise<void> }) {
  const [type, setType] = useState(event?.type || 'SNOWFALL')
  const [startedAt, setStartedAt] = useState(localDateTime(event?.startedAt))
  const [endedAt, setEndedAt] = useState(event?.endedAt ? localDateTime(event.endedAt) : '')
  const [factText, setFactText] = useState(event?.factText || '')
  const [forecastText, setForecastText] = useState(event?.forecastText || '')
  const [snowDepthCm, setSnowDepthCm] = useState(event?.snowDepthCm?.toString() || '')
  const [precipitationMm, setPrecipitationMm] = useState(event?.precipitationMm?.toString() || '')
  const [temperatureC, setTemperatureC] = useState(event?.temperatureC?.toString() || '')
  const [windMps, setWindMps] = useState(event?.windMps?.toString() || '')
  const [comment, setComment] = useState(event?.comment || '')
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const numeric = (value: string) => value === '' ? null : Number(value)
  const submit = async (submitEvent: FormEvent) => {
    submitEvent.preventDefault(); setBusy(true); setMessage('')
    try {
      const payload = {
        type, source: 'MANUAL', startedAt: new Date(startedAt).toISOString(), endedAt: endedAt ? new Date(endedAt).toISOString() : null,
        forecastText: forecastText || null, factText: factText || null, snowDepthCm: numeric(snowDepthCm),
        precipitationMm: numeric(precipitationMm), temperatureC: numeric(temperatureC), windMps: numeric(windMps), comment: comment || null,
      }
      if (event) await put(`/api/weather-events/${event.id}`, payload)
      else await post(`/api/settlements/${settlementId}/weather-events`, payload)
      await onSaved()
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось сохранить событие') }
    finally { setBusy(false) }
  }
  return <form className="panel weather-form" onSubmit={submit}>
    <div className="panel-head"><div><p className="eyebrow">Основание выезда</p><h2>{event ? 'Редактировать событие' : 'Новое погодное событие'}</h2></div><span>ручная фиксация</span></div>
    <div className="weather-form-grid">
      <label>Тип<select value={type} onChange={input => setType(input.target.value)}>{['SNOWFALL', 'HEAVY_SNOWFALL', 'BLIZZARD', 'ICE_RAIN', 'DRIFTING_SNOW', 'MANUAL_REASON', 'OTHER'].map(value => <option value={value} key={value}>{statusLabel[value] || value}</option>)}</select></label>
      <label>Начало<input type="datetime-local" value={startedAt} onChange={input => setStartedAt(input.target.value)} required /></label>
      <label>Завершение<input type="datetime-local" value={endedAt} onChange={input => setEndedAt(input.target.value)} /></label>
      <label>Снег, см<input type="number" min="0" step="0.1" value={snowDepthCm} onChange={input => setSnowDepthCm(input.target.value)} /></label>
      <label>Осадки, мм<input type="number" step="0.1" value={precipitationMm} onChange={input => setPrecipitationMm(input.target.value)} /></label>
      <label>Температура, °C<input type="number" step="0.1" value={temperatureC} onChange={input => setTemperatureC(input.target.value)} /></label>
      <label>Ветер, м/с<input type="number" min="0" step="0.1" value={windMps} onChange={input => setWindMps(input.target.value)} /></label>
      <label className="field-wide">Факт<textarea rows={2} value={factText} onChange={input => setFactText(input.target.value)} placeholder="Что произошло фактически" /></label>
      <label className="field-wide">Прогноз<textarea rows={2} value={forecastText} onChange={input => setForecastText(input.target.value)} placeholder="Какой прогноз был основанием решения" /></label>
      <label className="field-wide">Комментарий<textarea rows={2} value={comment} onChange={input => setComment(input.target.value)} /></label>
    </div>
    {message && <div className="alert alert-error">{message}</div>}
    <button className="button button-primary" disabled={busy}>{busy ? 'Сохраняем…' : 'Сохранить событие'}</button>
  </form>
}

export function WeatherList({ weather, timezone, onEdit }: { weather: WeatherEvent[]; timezone: string; onEdit?: (event: WeatherEvent) => void }) {
  return <section className="panel"><div className="panel-head"><div><p className="eyebrow">Основания решений</p><h2>Журнал погоды</h2></div></div>
    <div className="timeline">{weather.map(item => <article key={item.id}><i /><div><small>{formatDate(item.startedAt, timezone)} · {item.source === 'WEATHER_API' ? 'погодный API' : 'ручная запись'}</small><h3>{statusLabel[item.type] || item.type}</h3><p>{item.factText || item.forecastText || item.comment}</p></div>
      <div className="weather-actions"><strong>{item.snowDepthCm != null ? `${item.snowDepthCm} см` : item.temperatureC != null ? `${item.temperatureC} °C` : 'без замера'}</strong>{onEdit && <button className="button button-ghost" onClick={() => onEdit(item)}>Изменить</button>}</div></article>)}</div>
    {!weather.length && <div className="empty">Погодных событий пока нет.</div>}
  </section>
}
