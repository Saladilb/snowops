import { useState } from 'react'
import { post } from '../../api'
import { formatMoney } from '../../format'
import type { SeasonBudget, WeatherEvent, WorkOperation } from '../../types'

export function BudgetCreateForm({ settlementId, onCreated }: { settlementId: string; onCreated: () => Promise<void> }) {
  const now = new Date()
  const [seasonStart, setSeasonStart] = useState(`${now.getUTCFullYear()}-10-01`)
  const [seasonEnd, setSeasonEnd] = useState(`${now.getUTCFullYear() + 1}-04-30`)
  const [budgetRub, setBudgetRub] = useState(0)
  const [warningThresholdPercent, setWarningThresholdPercent] = useState(80)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  return <form className="panel review-form" onSubmit={async event => {
    event.preventDefault()
    setBusy(true)
    setError('')
    try {
      await post('/api/season-budgets', { settlementId, seasonStart, seasonEnd, budgetRub, warningThresholdPercent })
      await onCreated()
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Не удалось создать сезонный бюджет')
    } finally {
      setBusy(false)
    }
  }}>
    <div><p className="eyebrow">Финансовый контур</p><h2>Бюджет зимнего сезона</h2><p>Бюджет задаёт ориентир и предупреждение, но не меняет утверждённые суммы выездов.</p></div>
    <div className="review-grid"><label>Начало сезона<input type="date" required value={seasonStart} onChange={event => setSeasonStart(event.target.value)} /></label>
      <label>Конец сезона<input type="date" required value={seasonEnd} onChange={event => setSeasonEnd(event.target.value)} /></label>
      <label>Бюджет, ₽<input type="number" min="1" required value={budgetRub} onChange={event => setBudgetRub(Number(event.target.value))} /></label>
      <label>Предупреждение, %<input type="number" min="1" max="100" required value={warningThresholdPercent} onChange={event => setWarningThresholdPercent(Number(event.target.value))} /></label></div>
    {error && <div className="alert alert-error" role="alert">{error}</div>}
    <button className="button button-primary" disabled={busy || budgetRub <= 0 || seasonEnd < seasonStart}>{busy ? 'Сохраняем…' : 'Создать бюджет'}</button>
  </form>
}

export function OperationCreateForm({ settlementId, weather, budgets, onCreated }: {
  settlementId: string; weather: WeatherEvent[]; budgets: SeasonBudget[]; onCreated: (value: WorkOperation) => void
}) {
  const [reason, setReason] = useState('Уборка после снегопада')
  const [weatherEventId, setWeatherEventId] = useState('')
  const [seasonBudgetId, setSeasonBudgetId] = useState('')
  const [sla, setSla] = useState(120)
  const [budget, setBudget] = useState(0)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  return <form className="panel review-form" onSubmit={async event => {
    event.preventDefault()
    setBusy(true)
    setError('')
    try {
      onCreated(await post<WorkOperation>('/api/operations', {
        settlementId,
        weatherEventId: weatherEventId || null,
        seasonBudgetId: seasonBudgetId || null,
        reason: reason.trim(),
        responseSlaMinutes: sla,
        plannedBudgetRub: budget > 0 ? budget : null,
      }))
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Не удалось создать операцию')
    } finally {
      setBusy(false)
    }
  }}>
    <div><p className="eyebrow">Новая операция</p><h2>Основание, срок реакции и бюджет</h2><p>Машины и дороги добавляются отдельными выездами после создания операции.</p></div>
    <div className="review-grid"><label className="field-wide">Основание<input value={reason} maxLength={1000} required onChange={event => setReason(event.target.value)} /></label>
      <label>Погодное событие<select value={weatherEventId} onChange={event => setWeatherEventId(event.target.value)}><option value="">Без привязки</option>{weather.map(item => <option value={item.id} key={item.id}>{item.type} · {item.startedAt.slice(0, 10)}</option>)}</select></label>
      <label>Сезонный бюджет<select value={seasonBudgetId} onChange={event => setSeasonBudgetId(event.target.value)}><option value="">Без привязки</option>{budgets.map(item => <option value={item.id} key={item.id}>{item.seasonStart}—{item.seasonEnd} · {formatMoney(item.remainingRub)}</option>)}</select></label>
      <label>SLA выезда, минут<input type="number" min="0" max="10080" value={sla} onChange={event => setSla(Number(event.target.value))} /></label>
      <label>Плановый бюджет, ₽<input type="number" min="0" value={budget} onChange={event => setBudget(Number(event.target.value))} /></label></div>
    {!weatherEventId && <div className="alert alert-warning">Операцию можно создать без погодного события, но перед публикацией основание придётся зафиксировать отдельно.</div>}
    {error && <div className="alert alert-error" role="alert">{error}</div>}
    <button className="button button-primary" disabled={busy || !reason.trim() || sla < 0 || sla > 10080}>{busy ? 'Создаём…' : 'Создать операцию'}</button>
  </form>
}
