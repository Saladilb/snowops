import { useEffect, useState } from 'react'
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { api } from '../api'
import { AppShell } from '../components/AppShell'
import { Loading } from '../components/Loading'
import { MetricCard } from '../components/MetricCard'
import { StatusPill } from '../components/StatusPill'
import { PilotChecklist } from '../components/PilotChecklist'
import { PlanManager, ResourceManager, SessionForm, SettlementForm, SettlementSettings, WeatherForm, WeatherList } from '../components/AdminForms'
import { formatDate, formatDay, formatMoney, formatMonth, statusLabel } from '../format'
import { canManageSettlement, isSystemAdmin } from '../permissions'
import type { AuthUser, CleaningPlan, Contractor, RoadSegment, Settlement, Vehicle, WeatherEvent, WorkOperation, WorkSession } from '../types'

interface Props { section?: 'sessions' | 'weather' | 'resources' | 'settings' }

export function AdminDashboard({ section }: Props) {
  const pilotCore = import.meta.env.VITE_PRODUCT_MODE !== 'FULL'
  const { id } = useParams()
  const navigate = useNavigate()
  const [searchParams] = useSearchParams()
  const initialOperationId = searchParams.get('operationId') || ''
  const correctiveParentSessionId = searchParams.get('correctiveParentSessionId') || undefined
  const [settlements, setSettlements] = useState<Settlement[]>([])
  const [user, setUser] = useState<AuthUser | null>(null)
  const [settlement, setSettlement] = useState<Settlement | null>(null)
  const [roads, setRoads] = useState<RoadSegment[]>([])
  const [sessions, setSessions] = useState<WorkSession[]>([])
  const [contractors, setContractors] = useState<Contractor[]>([])
  const [vehicles, setVehicles] = useState<Vehicle[]>([])
  const [weather, setWeather] = useState<WeatherEvent[]>([])
  const [plans, setPlans] = useState<CleaningPlan[]>([])
  const [operations, setOperations] = useState<WorkOperation[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [showSessionForm, setShowSessionForm] = useState(Boolean(initialOperationId || correctiveParentSessionId))
  const [showSettlementForm, setShowSettlementForm] = useState(false)
  const [showPlanManager, setShowPlanManager] = useState(false)
  const [editingWeather, setEditingWeather] = useState<WeatherEvent | null | 'new'>(null)

  const loadSettlements = async () => {
    const result = await api<Settlement[]>('/api/settlements')
    setSettlements(result)
    return result
  }

  useEffect(() => {
    setLoading(true)
    setError('')
    Promise.all([loadSettlements(), api<AuthUser>('/api/auth/me')]).then(async ([list, authUser]) => {
      setUser(authUser)
      if (!id) return
      const current = list.find(item => item.id === id) || await api<Settlement>(`/api/settlements/${id}`)
      setSettlement(current)
      const [roadData, sessionData, contractorData, vehicleData, weatherData, planData, operationData] = await Promise.all([
        api<RoadSegment[]>(`/api/settlements/${id}/road-segments`),
        api<WorkSession[]>(`/api/settlements/${id}/work-sessions`),
        api<Contractor[]>(`/api/settlements/${id}/contractors`),
        api<Vehicle[]>(`/api/settlements/${id}/vehicles`),
        api<WeatherEvent[]>(`/api/settlements/${id}/weather-events`),
        api<CleaningPlan[]>(`/api/settlements/${id}/cleaning-plans`),
        pilotCore ? Promise.resolve([] as WorkOperation[]) : api<WorkOperation[]>(`/api/settlements/${id}/operations`),
      ])
      setRoads(roadData); setSessions(sessionData); setContractors(contractorData); setVehicles(vehicleData); setWeather(weatherData); setPlans(planData); setOperations(operationData)
    }).catch(caught => setError(caught instanceof Error ? caught.message : 'Не удалось загрузить данные'))
      .finally(() => setLoading(false))
  }, [id, pilotCore])

  const active = sessions.find(item => item.status === 'ACTIVE' || item.status === 'PAUSED')
  const latest = sessions[0]
  const needsReview = sessions.filter(item => item.status === 'COMPLETED')
  const readyToPublish = sessions.filter(item => item.status === 'REVIEWED')
  const gpsProblems = sessions.filter(item => ['DELAYED', 'LOST'].includes(item.gpsHealthStatus || ''))
  const activePlans = plans.filter(plan => plan.active)
  const primaryPlan = activePlans[0]
  const priorityRoads = roads.filter(road => road.priority === 'CRITICAL' || road.priority === 'MAIN').length
  const canManage = settlement ? canManageSettlement(user, settlement) : false
  const canCreateSettlement = isSystemAdmin(user)
  const portfolioRoads = settlements.reduce((sum, item) => sum + item.roadSegmentsCount, 0)
  const portfolioSessions = settlements.reduce((sum, item) => sum + item.workSessionsCount, 0)
  const publicObjects = settlements.filter(item => item.publicEnabled).length
  const pilotObjects = settlements.filter(item => item.productMode === 'FIRST_SNOWFALL').length

  if (loading) return <AppShell settlementName={settlement?.name}><Loading /></AppShell>

  if (!id) return <AppShell>
    <div className="page-head"><div><p className="eyebrow">Объекты SnowOps</p><h1>Посёлки</h1><p>Выберите объект или добавьте новый зимний контур.</p></div>
      {canCreateSettlement && <button className="button button-primary" onClick={() => setShowSettlementForm(value => !value)}>+ Добавить посёлок</button>}</div>
    {error && <div className="alert alert-error">{error}</div>}
    {canCreateSettlement && showSettlementForm && <SettlementForm onCreated={value => navigate(`/admin/settlements/${value.id}/first-snowfall`)} />}
    {settlements.length > 1 && <><div className="metric-grid portfolio-metrics">
      <MetricCard label="Территории" value={settlements.length} hint={`${pilotObjects} проходят первый снегопад`} />
      <MetricCard label="Дороги" value={portfolioRoads} hint="во всех доступных объектах" />
      <MetricCard label="Выезды" value={portfolioSessions} hint="сводная история объектов" />
      <MetricCard label="Страницы жителей" value={publicObjects} hint="публичный статус включён" tone={publicObjects === settlements.length ? 'accent' : 'default'} />
    </div>
    <section className="panel portfolio-summary"><p className="eyebrow">Сводка нескольких территорий</p><h2>Один вход для всей управляющей компании</h2><p>Карточки ниже показывают масштаб каждого объекта. Детальная сравнительная аналитика остаётся следующим этапом после первых реальных внедрений.</p></section></>}
    <div className="settlement-grid">
      {settlements.map(item => <Link key={item.id} to={`/admin/settlements/${item.id}`} className="settlement-card">
        <span className="settlement-symbol">{item.name.slice(0, 1)}</span>
        <div><small>{item.region || 'Регион не указан'}</small><h2>{item.name}</h2><p>{item.roadSegmentsCount} дорог · {item.workSessionsCount} выездов</p></div>
        <span className="arrow">→</span>
      </Link>)}
    </div>
  </AppShell>

  if (!settlement) return <AppShell><div className="alert alert-error">Посёлок не найден</div></AppShell>

  return <AppShell settlementName={settlement.name}>
    <div className="page-head">
      <div><p className="eyebrow">{section === 'weather' ? 'Погодные основания' : section === 'sessions' ? 'Журнал работ' : section === 'resources' ? 'Исполнители' : section === 'settings' ? 'Параметры объекта' : 'Оперативная картина'}</p>
        <h1>{section === 'weather' ? 'Погодные события' : section === 'sessions' ? 'Выезды техники' : section === 'resources' ? 'Подрядчики и техника' : section === 'settings' ? 'Настройки посёлка' : settlement.name}</h1>
        <p>{settlement.addressText}</p></div>
      <div className="head-actions">
        <a className="button button-ghost" href={`/p/${settlement.publicSlug}`} target="_blank" rel="noreferrer">Публичная страница ↗</a>
        {canManage && (section === 'weather'
          ? <button className="button button-primary" onClick={() => setEditingWeather(current => current ? null : 'new')}>{editingWeather ? 'Закрыть форму' : '+ Погодное событие'}</button>
          : section !== 'resources' && section !== 'settings' && <button className="button button-primary" onClick={() => setShowSessionForm(value => !value)}>+ Новый выезд</button>)}
      </div>
    </div>
    {error && <div className="alert alert-error">{error}</div>}

    {!section && <><section className="pilot-action-strip" aria-label="Что требует внимания">
      <div><small>Проверить результат</small><strong>{needsReview.length}</strong>{needsReview[0] && <Link to={`/admin/work-sessions/${needsReview[0].id}`}>Открыть первый →</Link>}</div>
      <div><small>После проверки</small><strong>{readyToPublish.length}</strong>{readyToPublish[0] && <Link to={`/admin/work-sessions/${readyToPublish[0].id}`}>Открыть решение →</Link>}</div>
      <div className={gpsProblems.length ? 'attention' : ''}><small>Проблемы GPS</small><strong>{gpsProblems.length}</strong>{gpsProblems[0] && <Link to={`/admin/work-sessions/${gpsProblems[0].id}`}>Проверить →</Link>}</div>
    </section>
    <PilotChecklist settlement={settlement} roads={roads} contractors={contractors} weather={weather} plans={plans} sessions={sessions} onCreateSession={canManage ? () => setShowSessionForm(true) : undefined} /></>}

    {canManage && showSessionForm && <SessionForm settlement={settlement} contractors={contractors} vehicles={vehicles} weather={weather} plans={activePlans} operations={operations}
      initialOperationId={initialOperationId} correctiveParentSessionId={correctiveParentSessionId}
      onCreated={session => navigate(`/admin/work-sessions/${session.id}`)} />}

    {canManage && showPlanManager && <PlanManager settlementId={settlement.id} roads={roads} plans={plans}
      onChanged={async () => setPlans(await api(`/api/settlements/${settlement.id}/cleaning-plans`))} />}

    {section === 'settings' ? (canManage
      ? <SettlementSettings settlement={settlement} onSaved={value => { setSettlement(value); void loadSettlements() }} />
      : <section className="panel"><h2>Параметры объекта</h2><p>Режим только для чтения. Изменять настройки может администратор посёлка или организации.</p></section>)
    : section === 'resources' ? (canManage
      ? <ResourceManager settlementId={settlement.id} contractors={contractors} vehicles={vehicles} onChanged={async () => {
          const [nextContractors, nextVehicles] = await Promise.all([api<Contractor[]>(`/api/settlements/${settlement.id}/contractors`), api<Vehicle[]>(`/api/settlements/${settlement.id}/vehicles`)])
          setContractors(nextContractors); setVehicles(nextVehicles)
        }} />
      : <section className="panel"><h2>Подрядчики и техника</h2><p>{contractors.length} подрядчиков · {vehicles.length} единиц техники. Редактирование недоступно в роли наблюдателя.</p></section>)
    : section === 'weather' ? <>{canManage && editingWeather && <WeatherForm settlementId={settlement.id} event={editingWeather === 'new' ? undefined : editingWeather} onSaved={async () => {
      setWeather(await api(`/api/settlements/${settlement.id}/weather-events`)); setEditingWeather(null)
    }} />}<WeatherList weather={weather} timezone={settlement.timezone} onEdit={canManage ? setEditingWeather : undefined} /></> : <>
      <div className="metric-grid">
        <MetricCard label="Дорожных сегментов" value={roads.length} hint={`${priorityRoads} приоритетных`} />
        <MetricCard label="Текущий статус" value={active ? 'Техника работает' : latest ? statusLabel[latest.status] : 'Нет выездов'} tone={active ? 'accent' : 'default'} />
        <MetricCard label="Выездов в журнале" value={sessions.length} hint="история не перезаписывается" />
        <MetricCard label="Публичный доступ" value={settlement.publicEnabled ? 'Включён' : 'Выключен'} hint={`/p/${settlement.publicSlug}`} />
      </div>

      {active && <section className="live-banner">
        <div><StatusPill status={active.status} pulse /><h2>{active.reason}</h2><p>{active.vehicleName} · старт {formatDate(active.startedAt, settlement.timezone)}</p></div>
        <Link className="button button-light" to={`/admin/work-sessions/${active.id}`}>Открыть выезд →</Link>
      </section>}

      <div className="content-grid two-one">
        <section className="panel">
          <div className="panel-head"><div><p className="eyebrow">Последние операции</p><h2>Журнал выездов</h2></div><span>{sessions.length}</span></div>
          <div className="session-list">
            {sessions.map(session => <Link to={`/admin/work-sessions/${session.id}`} key={session.id} className="session-row">
              <div className="session-date"><b>{formatDay(session.createdAt, settlement.timezone)}</b><small>{formatMonth(session.createdAt, settlement.timezone)}</small></div>
              <div className="session-main"><StatusPill status={session.status} />{session.sessionMode === 'TEST' && <span className="status-pill">ТЕСТ</span>}<h3>{session.reason}</h3><p>{session.vehicleName || 'Техника не назначена'} · {formatDate(session.startedAt || session.createdAt, settlement.timezone)}</p>{session.operationReason && <small>Операция: {session.operationReason}</small>}</div>
              <div className="session-cost"><strong>{formatMoney(session.cost?.calculatedAmountRub)}</strong><span>→</span></div>
            </Link>)}
            {!sessions.length && <div className="empty">Выездов пока нет.</div>}
          </div>
        </section>
        <aside className="panel winter-plan">
          <p className="eyebrow">Зимний план</p><h2>{primaryPlan?.name || 'План не задан'}</h2>
          <p>{primaryPlan?.description || 'Без плана будут обработаны все активные зимние дороги.'}</p>
          <div className="plan-stat"><span>Участков в плане</span><strong>{primaryPlan?.segmentsCount || roads.filter(road => road.winterActive).length}</strong></div>
          <div className="plan-stat"><span>Подрядчик</span><strong>{contractors[0]?.name || 'Не назначен'}</strong></div>
          <div className="plan-stat"><span>Базовая ставка</span><strong>{formatMoney(contractors[0]?.defaultHourlyRateRub)}</strong></div>
          {canManage && <button className="button button-secondary" onClick={() => setShowPlanManager(value => !value)}>{showPlanManager ? 'Закрыть редактор' : 'Управлять планами'}</button>}
          <Link className="text-link" to={`/admin/settlements/${settlement.id}/map`}>Проверить приоритеты дорог →</Link>
        </aside>
      </div>
    </>}
  </AppShell>
}
