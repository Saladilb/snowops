import { Link } from 'react-router-dom'
import { formatMoney } from '../format'
import type { CleaningPlan, Contractor, RoadSegment, Settlement, WeatherEvent, WorkSession } from '../types'

export function PilotChecklist({ settlement, roads, contractors, weather, plans, sessions, onCreateSession }: {
  settlement: Settlement
  roads: RoadSegment[]
  contractors: Contractor[]
  weather: WeatherEvent[]
  plans: CleaningPlan[]
  sessions: WorkSession[]
  onCreateSession?: () => void
}) {
  const items = [
    { label: 'Нарисовать или импортировать дороги', done: roads.length > 0, hint: roads.length ? `${roads.length} сегментов` : 'Без дорог GPS не даст нормального отчёта', to: `/admin/settlements/${settlement.id}/map`, action: 'Открыть карту' },
    { label: 'Отметить приоритеты', done: roads.some(road => road.priority === 'CRITICAL' || road.priority === 'MAIN'), hint: 'Въезд и главные дороги должны быть первыми', to: `/admin/settlements/${settlement.id}/map`, action: 'Приоритеты' },
    { label: 'Завести подрядчика и ставку', done: contractors.length > 0, hint: contractors[0] ? `${contractors[0].name} · ${formatMoney(contractors[0].defaultHourlyRateRub)}/ч` : 'Нужны правила денег до первого выезда', to: `/admin/settlements/${settlement.id}/resources`, action: 'Исполнители' },
    { label: 'Создать зимний план', done: plans.some(plan => plan.active), hint: plans[0]?.name || 'Можно стартовать со всех активных дорог', to: `/admin/settlements/${settlement.id}`, action: 'План' },
    { label: 'Создать погодное основание', done: weather.length > 0, hint: weather.length ? `${weather.length} событий` : 'Это объясняет, почему вызвали технику', to: `/admin/settlements/${settlement.id}/weather`, action: 'Погода' },
    { label: 'Проверить публичную страницу', done: settlement.publicEnabled, hint: `/p/${settlement.publicSlug}`, to: `/p/${settlement.publicSlug}`, action: 'Публичная' },
  ]
  const done = items.filter(item => item.done).length
  const next = items.find(item => !item.done)
  const ready = done === items.length
  return <section className="panel pilot-checklist">
    <div className="panel-head"><div><p className="eyebrow">Первый запуск</p><h2>{done}/{items.length} шагов закрыто</h2></div><span>{ready ? 'Контур готов' : 'Следующий шаг ниже'}</span></div>
    {!ready && next && <div className="viz-callout">
      <b>Сейчас сделайте: {next.label}</b><p>{next.hint}</p><Link to={next.to} className="button button-primary">{next.action} →</Link>
    </div>}
    {ready && <div className="viz-callout">
      <b>{sessions.length ? 'Можно создавать следующий выезд' : 'Создайте тестовый выезд'}</b>
      <p>Все обязательные настройки готовы. После создания отправьте водительскую ссылку и проверьте полный цикл до публикации отчёта.</p>
      {onCreateSession && <button type="button" className="button button-primary" onClick={onCreateSession}>+ Новый выезд</button>}
    </div>}
    <div className="checklist-grid">{items.map(item => <div key={item.label} className={item.done ? 'checklist-item done' : 'checklist-item'}>
      <strong>{item.done ? '✓' : '•'} {item.label}</strong><p>{item.hint}</p><Link to={item.to} className="text-link">{item.action} →</Link>
    </div>)}</div>
  </section>
}
