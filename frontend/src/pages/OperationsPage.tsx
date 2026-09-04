import { useEffect, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { api } from '../api'
import { AppShell } from '../components/AppShell'
import { Loading } from '../components/Loading'
import { MetricCard } from '../components/MetricCard'
import { StatusPill } from '../components/StatusPill'
import { formatDate, formatMoney } from '../format'
import { canManageSettlement } from '../permissions'
import type {
  AuthUser, FinancialDispute, OperationIncident, OperationMaterial, OperationSessionSummary, OperationWorkspace, SeasonBudget, Settlement,
  WeatherEvent, WorkOperation,
} from '../types'
import { BudgetCreateForm, OperationCreateForm } from '../components/operations/OperationCreateForms'
import { DisputeActions, IncidentForm, IncidentResolution, MaterialForm } from '../components/operations/OperationResourceForms'
import { incidentLabels, materialLabels } from '../components/operations/operationLabels'
import { OperationAttentionPanel } from '../components/operations/OperationAttentionPanel'

export function OperationsPage() {
  const { id: settlementId, operationId } = useParams()
  return operationId ? <OperationDetail operationId={operationId} /> : <OperationsList settlementId={settlementId} />
}

function OperationsList({ settlementId }: { settlementId?: string }) {
  const navigate = useNavigate()
  const [settlement, setSettlement] = useState<Settlement | null>(null)
  const [user, setUser] = useState<AuthUser | null>(null)
  const [operations, setOperations] = useState<WorkOperation[]>([])
  const [weather, setWeather] = useState<WeatherEvent[]>([])
  const [budgets, setBudgets] = useState<SeasonBudget[]>([])
  const [loading, setLoading] = useState(true)
  const [message, setMessage] = useState('')
  const [showForm, setShowForm] = useState(false)
  const [showBudgetForm, setShowBudgetForm] = useState(false)
  const [filter, setFilter] = useState<'OPEN' | 'ATTENTION' | 'ALL'>('OPEN')

  const load = async () => {
    if (!settlementId) return
    const [settlementData, operationData, weatherData, budgetData, authUser] = await Promise.all([
      api<Settlement>(`/api/settlements/${settlementId}`),
      api<WorkOperation[]>(`/api/settlements/${settlementId}/operations`),
      api<WeatherEvent[]>(`/api/settlements/${settlementId}/weather-events`),
      api<SeasonBudget[]>(`/api/settlements/${settlementId}/season-budgets`),
      api<AuthUser>('/api/auth/me'),
    ])
    setSettlement(settlementData); setOperations(operationData); setWeather(weatherData); setBudgets(budgetData); setUser(authUser)
  }
  useEffect(() => { void load().catch(error => setMessage(error instanceof Error ? error.message : 'Ошибка загрузки')).finally(() => setLoading(false)) }, [settlementId])

  if (loading || !settlement) return <AppShell><Loading label="Загружаем операции" /></AppShell>
  const canManage = canManageSettlement(user, settlement)
  const visibleOperations = operations.filter(item => {
    if (filter === 'ALL') return true
    if (filter === 'OPEN') return !['PUBLISHED', 'CANCELLED'].includes(item.status)
    const forecast = item.totalForecastAmountRub ?? item.effectiveForecastAmountRub ?? item.calculatedAmountRub
    return Boolean(!item.weatherEventId || item.workSessionIds.length === 0 || item.status === 'PLANNED' || item.status === 'COMPLETED' || item.status === 'REVIEWED'
      || item.activeSessions > 0 || item.plannedCorrectiveSessions > 0 || item.completedSessionsAwaitingReview > 0 || item.reviewedSessionsAwaitingPublication > 0
      || item.sessionsAwaitingDriverSync > 0 || item.openIncidents > 0 || item.openFinancialDisputes > 0 || item.unpricedMaterials > 0
      || item.slaBreached || item.plannedBudgetRub != null && forecast != null && forecast > item.plannedBudgetRub)
  })
  return <AppShell settlementName={settlement.name} settlementId={settlement.id}>
    <div className="page-head"><div><p className="eyebrow">Несколько машин и общий результат</p><h1>Операции уборки</h1><p>Операция объединяет тракторы, погрузчики, материалы, инциденты, SLA и общий бюджет.</p></div>
      {canManage && <div className="head-actions"><button className="button button-ghost" onClick={() => setShowBudgetForm(value => !value)}>{showBudgetForm ? 'Закрыть бюджет' : '+ Бюджет сезона'}</button><button className="button button-primary" onClick={() => setShowForm(value => !value)}>{showForm ? 'Закрыть' : '+ Новая операция'}</button></div>}</div>
    {message && <div className="alert alert-error">{message}</div>}
    {canManage && showBudgetForm && <BudgetCreateForm settlementId={settlement.id} onCreated={async () => { setShowBudgetForm(false); await load() }} />}
    {canManage && showForm && <OperationCreateForm settlementId={settlement.id} weather={weather} budgets={budgets} onCreated={value => navigate(`/admin/operations/${value.id}`)} />}
    <div className="metric-grid">
      <MetricCard label="Операций" value={operations.length} />
      <MetricCard label="Активных" value={operations.filter(item => item.status === 'ACTIVE').length} tone="accent" />
      <MetricCard label="Сигналов внимания" value={operations.reduce((sum, item) =>
        sum + item.openIncidents + item.openFinancialDisputes + item.plannedCorrectiveSessions + item.completedSessionsAwaitingReview
          + item.reviewedSessionsAwaitingPublication + item.sessionsAwaitingDriverSync + item.unpricedMaterials, 0)} />
      <MetricCard label="Утверждено" value={formatMoney(operations.reduce((sum, item) => sum + Number(item.approvedAmountRub || 0), 0))} />
    </div>
    <section className="panel"><div className="operation-filter" role="group" aria-label="Фильтр операций">
      <button type="button" className={filter === 'OPEN' ? 'button button-secondary' : 'button button-ghost'} onClick={() => setFilter('OPEN')}>В работе</button>
      <button type="button" className={filter === 'ATTENTION' ? 'button button-secondary' : 'button button-ghost'} onClick={() => setFilter('ATTENTION')}>Требуют внимания</button>
      <button type="button" className={filter === 'ALL' ? 'button button-secondary' : 'button button-ghost'} onClick={() => setFilter('ALL')}>Все</button>
    </div><div className="table-wrap"><table><thead><tr><th>Операция</th><th>Статус</th><th>Машины</th><th>SLA</th><th>Бюджет</th><th>Прогноз</th></tr></thead>
      <tbody>{visibleOperations.map(item => <tr key={item.id}><td><Link to={`/admin/operations/${item.id}`}><b>{item.reason}</b></Link><small>{formatDate(item.createdAt, settlement.timezone)}</small></td>
        <td><StatusPill status={item.status} /></td><td>{item.workSessionIds.length}
          {(item.activeSessions > 0 || item.plannedCorrectiveSessions > 0 || item.completedSessionsAwaitingReview > 0 || item.reviewedSessionsAwaitingPublication > 0 || item.sessionsAwaitingDriverSync > 0) && <small>
            {[
              item.activeSessions > 0 ? `${item.activeSessions} в работе` : '',
              item.plannedCorrectiveSessions > 0 ? `${item.plannedCorrectiveSessions} корректирующих запланировано` : '',
              item.sessionsAwaitingDriverSync > 0 ? `${item.sessionsAwaitingDriverSync} ждут телефон` : '',
              item.completedSessionsAwaitingReview > 0 ? `${item.completedSessionsAwaitingReview} на проверке` : '',
              item.reviewedSessionsAwaitingPublication > 0 ? `${item.reviewedSessionsAwaitingPublication} после проверки` : '',
            ].filter(Boolean).join(' · ')}
          </small>}</td>
        <td>{item.actualResponseMinutes == null ? '—' : `${item.actualResponseMinutes} мин`}{item.slaBreached && <small>просрочено</small>}</td>
        <td>{formatMoney(item.plannedBudgetRub)}</td><td>{formatMoney(item.totalForecastAmountRub ?? item.effectiveForecastAmountRub ?? item.calculatedAmountRub)}</td></tr>)}</tbody></table></div>
      {!visibleOperations.length && <div className="empty">В выбранном фильтре операций нет.</div>}</section>
  </AppShell>
}

function OperationDetail({ operationId }: { operationId: string }) {
  const [operation, setOperation] = useState<WorkOperation | null>(null)
  const [settlement, setSettlement] = useState<Settlement | null>(null)
  const [user, setUser] = useState<AuthUser | null>(null)
  const [sessions, setSessions] = useState<OperationSessionSummary[]>([])
  const [materials, setMaterials] = useState<OperationMaterial[]>([])
  const [incidents, setIncidents] = useState<OperationIncident[]>([])
  const [disputes, setDisputes] = useState<FinancialDispute[]>([])
  const [message, setMessage] = useState('')
  const [loading, setLoading] = useState(true)

  const load = async () => {
    const [workspace, authUser] = await Promise.all([
      api<OperationWorkspace>(`/api/operations/${operationId}/workspace`),
      api<AuthUser>('/api/auth/me'),
    ])
    setOperation(workspace.operation)
    setSettlement(workspace.settlement)
    setSessions(workspace.sessions)
    setMaterials(workspace.materials)
    setIncidents(workspace.incidents)
    setDisputes(workspace.disputes)
    setUser(authUser)
  }
  useEffect(() => { void load().catch(error => setMessage(error instanceof Error ? error.message : 'Ошибка загрузки')).finally(() => setLoading(false)) }, [operationId])
  const refresh = async () => { try { await load() } catch (error) { setMessage(error instanceof Error ? error.message : 'Ошибка обновления') } }

  if (loading || !operation || !settlement) return <AppShell><Loading label="Собираем общую операцию" /></AppShell>
  const canManage = canManageSettlement(user, settlement)
  return <AppShell settlementName={settlement.name} settlementId={settlement.id}>
    <div className="page-head"><div><p className="eyebrow"><Link to={`/admin/settlements/${settlement.id}/operations`}>← Все операции</Link></p><h1>{operation.reason}</h1><p>{operation.workSessionIds.length} машин · создано {formatDate(operation.createdAt, settlement.timezone)}</p></div><StatusPill status={operation.status} /></div>
    {message && <div className="alert alert-error">{message}</div>}
    <OperationAttentionPanel operation={operation} sessions={sessions} incidents={incidents} disputes={disputes} />
    <div className="metric-grid"><MetricCard label="Плановый бюджет" value={formatMoney(operation.plannedBudgetRub)} /><MetricCard label="Расчёт" value={formatMoney(operation.calculatedAmountRub)} /><MetricCard label="Прогноз работ" value={formatMoney(operation.effectiveForecastAmountRub)} hint={`${operation.approvedSessions} из ${operation.costedSessions} рассчитанных выездов утверждено`} /><MetricCard label="Материалы" value={formatMoney(operation.materialAmountRub)} hint={operation.unpricedMaterials ? `${operation.unpricedMaterials} поз. без стоимости` : undefined} /><MetricCard label="Общий прогноз" value={formatMoney(operation.totalForecastAmountRub)} tone="accent" /><MetricCard label="Утверждено за работы" value={formatMoney(operation.approvedAmountRub)} /></div>

    <section className="panel"><div className="panel-head"><div><p className="eyebrow">Техника</p><h2>Выезды операции</h2></div><span>{sessions.length}</span></div>
      <div className="session-list">{sessions.map(item => <Link className="session-row" to={`/admin/work-sessions/${item.id}`} key={item.id}><div className="session-main"><StatusPill status={item.status} />{item.sessionMode === 'TEST' && <span className="status-pill">ТЕСТ</span>}<h3>{item.vehicleName || 'Техника не указана'}</h3><p>{item.contractorName || 'Подрядчик не указан'} · {item.driverName || 'Водитель не указан'}</p>{item.correctiveParentSessionId && <small>Корректирующий выезд</small>}{item.status === 'COMPLETED' && !item.driverSyncConfirmedAt && !item.driverInputClosedAt && (!item.driverInputDeadlineAt || Date.parse(item.driverInputDeadlineAt) > Date.now()) && <small>Ожидается синхронизация телефона</small>}{item.status === 'COMPLETED' && !item.driverSyncConfirmedAt && !item.driverInputClosedAt && item.driverInputDeadlineAt && Date.parse(item.driverInputDeadlineAt) <= Date.now() && <small>Окно догрузки истекло — можно закрывать проверку</small>}</div><div className="session-cost"><strong>{formatMoney(item.approvedAmountRub ?? item.calculatedAmountRub)}</strong><span>→</span></div></Link>)}</div>
      {!sessions.length && <div className="empty">Добавьте выезды к этой операции через форму создания выезда.</div>}</section>

    <div className="content-grid two-one"><section className="panel"><div className="panel-head"><div><p className="eyebrow">Расходники</p><h2>Материалы и вывоз</h2></div></div>
      {canManage && <MaterialForm operationId={operation.id} sessions={sessions} onSaved={refresh} />}
      <div className="table-wrap"><table><thead><tr><th>Тип</th><th>Количество</th><th>Сумма</th><th>Комментарий</th></tr></thead><tbody>{materials.map(item => <tr key={item.id}><td>{materialLabels[item.materialType] || item.materialType}</td><td>{item.quantity} {item.unit}</td><td>{formatMoney(item.totalAmountRub)}</td><td>{item.comment || '—'}</td></tr>)}</tbody></table></div></section>
      <aside className="panel"><p className="eyebrow">SLA</p><h2>{operation.slaBreached ? 'Нарушено' : operation.actualResponseMinutes == null ? 'Ожидает старта' : 'Выполнено'}</h2><p>{operation.actualResponseMinutes == null ? 'Фактическое время появится после старта первой машины.' : `Первая машина выехала через ${operation.actualResponseMinutes} мин при нормативе ${operation.responseSlaMinutes ?? '—'} мин.`}</p></aside></div>

    <section className="panel"><div className="panel-head"><div><p className="eyebrow">Отклонения</p><h2>Инциденты</h2></div><span>{incidents.filter(item => item.status === 'OPEN').length} открыто</span></div>
      {canManage && <IncidentForm operationId={operation.id} sessions={sessions} onSaved={refresh} />}
      <div className="table-wrap"><table><thead><tr><th>Тип</th><th>Описание</th><th>Статус</th><th>Решение</th></tr></thead><tbody>{incidents.map(item => <tr key={item.id}><td>{incidentLabels[item.incidentType] || item.incidentType}</td><td>{item.description}</td><td><StatusPill status={item.status} /></td><td>{item.status === 'OPEN' && canManage ? <IncidentResolution item={item} onSaved={refresh} /> : item.resolution || '—'}</td></tr>)}</tbody></table></div></section>

    {disputes.length > 0 && <section className="panel"><div className="panel-head"><div><p className="eyebrow">Деньги</p><h2>Финансовые споры</h2></div></div>
      <div className="table-wrap"><table><thead><tr><th>Выезд</th><th>Заявлено</th><th>Расчёт</th><th>Статус</th><th>Решение</th></tr></thead><tbody>{disputes.map(item => <tr key={item.id || item.workSessionId}><td><Link to={`/admin/work-sessions/${item.workSessionId}`}>Открыть выезд</Link></td><td>{formatMoney(item.claimedAmountRub)}</td><td>{formatMoney(item.calculatedAmountRub)}</td><td><StatusPill status={item.status} /></td><td>{item.id && canManage && (item.status === 'OPEN' || item.status === 'PENDING_SECOND_APPROVAL') ? <DisputeActions item={item} onSaved={refresh} /> : item.resolution || '—'}</td></tr>)}</tbody></table></div></section>}
  </AppShell>
}

