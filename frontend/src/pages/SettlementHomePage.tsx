import { useEffect, useMemo, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { api } from '../api'
import { AppShell } from '../components/AppShell'
import { Loading } from '../components/Loading'
import { MetricCard } from '../components/MetricCard'
import { StatusPill } from '../components/StatusPill'
import { canManageSettlement } from '../permissions'
import { formatDate, formatMoney, statusLabel } from '../format'
import { sharePublicResult } from '../publicShare'
import type { Activation, AuthUser, ResidentIssue, RoadSegment, Settlement, WorkSession } from '../types'

function coveragePercent(session?: WorkSession): number | null {
  if (!session?.coverage?.length) return null
  return Math.round(session.coverage.reduce((sum, item) => sum + (item.coveragePercent || 0), 0) / session.coverage.length)
}

export function SettlementHomePage() {
  const { id = '' } = useParams()
  const [settlement, setSettlement] = useState<Settlement | null>(null)
  const [sessions, setSessions] = useState<WorkSession[]>([])
  const [roads, setRoads] = useState<RoadSegment[]>([])
  const [activation, setActivation] = useState<Activation | null>(null)
  const [residentIssues, setResidentIssues] = useState<ResidentIssue[]>([])
  const [user, setUser] = useState<AuthUser | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [message, setMessage] = useState('')

  useEffect(() => {
    setLoading(true); setError('')
    Promise.all([
      api<Settlement>(`/api/settlements/${id}`),
      api<WorkSession[]>(`/api/settlements/${id}/work-sessions`),
      api<RoadSegment[]>(`/api/settlements/${id}/road-segments`),
      api<AuthUser>('/api/auth/me'),
      api<ResidentIssue[]>(`/api/settlements/${id}/resident-issues?limit=100`),
    ]).then(async ([settlementData, sessionData, roadData, authUser, issueData]) => {
      setSettlement(settlementData); setSessions(sessionData); setRoads(roadData); setUser(authUser); setResidentIssues(issueData)
      if (canManageSettlement(authUser, settlementData)) {
        setActivation(await api<Activation>(`/api/settlements/${id}/activation`))
      }
    }).catch(caught => setError(caught instanceof Error ? caught.message : 'Не удалось открыть объект'))
      .finally(() => setLoading(false))
  }, [id])

  const active = sessions.find(item => item.status === 'ACTIVE' || item.status === 'PAUSED')
  const needsReview = sessions.filter(item => item.status === 'COMPLETED')
  const readyToPublish = sessions.filter(item => item.status === 'REVIEWED')
  const latest = sessions[0]
  const latestPublished = sessions.find(item => item.status === 'PUBLISHED')
  const winterRoads = roads.filter(item => item.winterActive)
  const openResidentIssues = residentIssues.filter(item => !['RESOLVED', 'REJECTED', 'DUPLICATE'].includes(item.status))
  const newResidentIssues = openResidentIssues.filter(item => item.status === 'NEW')
  const canManage = !!user && canManageSettlement(user, settlement)
  const activeCoverage = coveragePercent(active)
  const latestCoverage = coveragePercent(latestPublished || latest)
  const latestPublicUrl = latest?.reports.find(item => item.type === 'PUBLIC' && item.status === 'PUBLISHED')?.publicUrl
  const attention = useMemo(() => {
    if (newResidentIssues[0]) return { title: `Новое обращение: ${newResidentIssues[0].roadSegmentName}`, path: `/admin/settlements/${id}/issues`, kind: 'issue' }
    if (needsReview[0]) return { title: 'Проверить завершённый выезд', path: `/admin/work-sessions/${needsReview[0].id}`, kind: 'review' }
    if (readyToPublish[0]) return { title: 'Опубликовать результат жителям', path: `/admin/work-sessions/${readyToPublish[0].id}`, kind: 'publish' }
    if (activation && activation.completedSteps < activation.totalSteps) return { title: activation.nextAction, path: activation.nextActionPath, kind: 'activation' }
    return { title: 'Новая уборка не требуется', path: `/admin/settlements/${id}/work-sessions`, kind: 'ok' }
  }, [newResidentIssues, needsReview, readyToPublish, activation, id])

  if (loading) return <AppShell><Loading label="Собираем оперативную картину" /></AppShell>
  if (!settlement) return <AppShell><div className="alert alert-error">{error || 'Объект не найден'}</div></AppShell>

  return <AppShell settlementName={settlement.name} settlementId={settlement.id}>
    <div className="page-head home-head"><div><p className="eyebrow">Оперативная картина</p><h1>{settlement.name}</h1><p>{settlement.addressText || 'Адрес территории не указан'}</p></div>
      <div className="head-actions"><a className="button button-ghost" href={`/p/${settlement.publicSlug}`} target="_blank" rel="noreferrer">Страница жителей ↗</a>
        {activation && <Link className="button button-primary" to={`/admin/settlements/${id}/first-snowfall`}>{activation.status === 'COMPLETED' ? 'Результат пилота' : 'Первый снегопад'}</Link>}</div></div>
    {error && <div className="alert alert-error">{error}</div>}
    {message && <div className="alert alert-success">{message}</div>}

    {active && <section className="home-live"><div><p className="eyebrow">Уборка идёт сейчас</p><h2>{active.vehicleName || 'Техника'} · {active.driverName || 'водитель'}</h2>
      <p>Начало {formatDate(active.startedAt)} · GPS {active.gpsHealthStatus || 'UNKNOWN'}</p></div>
      <div><strong>{activeCoverage == null ? '—' : `${activeCoverage}%`}</strong><span>покрытие</span><Link className="button button-light" to={`/admin/work-sessions/${active.id}`}>Открыть</Link></div></section>}

    <section className={`home-attention home-attention-${attention.kind}`}><div><p className="eyebrow">Сейчас важно</p><h2>{attention.title}</h2>
      <p>{newResidentIssues.length ? `${newResidentIssues.length} новых сообщений жителей требуют подтверждения или повторного проезда.` : needsReview.length ? 'Покрытие уже рассчитано. Нужно принять решение по спорным участкам и сумме.' : readyToPublish.length ? 'Проверка завершена. Жители пока не видят новый результат.' : activation ? `${activation.completedSteps} из ${activation.totalSteps} шагов быстрого запуска завершены.` : 'Критичных действий нет.'}</p></div>
      <Link className="button button-primary" to={attention.path}>Перейти</Link></section>

    <div className="metrics-grid home-metrics">
      <MetricCard label="Зимние дороги" value={winterRoads.length} hint="участков в текущем контуре" />
      <MetricCard label="Требуют проверки" value={needsReview.length} hint="завершённых выездов" tone={needsReview.length > 0 ? 'warning' : 'default'} />
      <MetricCard label="Ждут публикации" value={readyToPublish.length} hint="подтверждённых результатов" tone={readyToPublish.length > 0 ? 'warning' : 'default'} />
      <MetricCard label="Обращения жителей" value={openResidentIssues.length} hint={`${newResidentIssues.length} новых`} tone={openResidentIssues.length > 0 ? 'warning' : 'default'} />
      <MetricCard label="Последнее покрытие" value={latestCoverage == null ? '—' : `${latestCoverage}%`} hint={latestPublished ? 'опубликованный результат' : 'последний доступный результат'} tone={latestCoverage != null && latestCoverage >= 90 ? 'accent' : 'default'} />
    </div>

    <div className="home-grid">
      <section className="panel home-result"><div className="panel-head"><div><p className="eyebrow">Последний результат</p><h2>{latest ? (statusLabel[latest.status] || latest.status) : 'Выездов ещё не было'}</h2></div>{latest && <StatusPill status={latest.status} />}</div>
        {!latest && <div className="empty">Создайте первый выезд через быстрый сценарий. После завершения здесь появится итог без поиска по журналам.</div>}
        {latest && <><div className="home-result-grid"><div><small>Причина</small><strong>{latest.reason}</strong></div><div><small>Техника</small><strong>{latest.vehicleName || 'Не указана'}</strong></div>
          <div><small>Покрытие</small><strong>{coveragePercent(latest) == null ? 'Не рассчитано' : `${coveragePercent(latest)}%`}</strong></div><div><small>Стоимость</small><strong>{formatMoney(latest.cost?.approvedAmountRub ?? latest.cost?.calculatedAmountRub)}</strong></div>
          <div><small>Фото и видео</small><strong>{latest.evidence.length}</strong></div><div><small>Отклонения</small><strong>{latest.qualityWarnings.length}</strong></div></div>
          <div className="form-actions"><Link className="button button-primary" to={`/admin/work-sessions/${latest.id}`}>Открыть результат</Link>
            {latest.status === 'PUBLISHED' && latestPublicUrl && <><a className="button button-secondary" href={latestPublicUrl} target="_blank" rel="noreferrer">Показать жителям</a>
              <button className="button button-secondary" onClick={() => void sharePublicResult(settlement.publicSlug, latestPublicUrl, latest.id).then(result => { if (result) setMessage(result) }).catch(caught => setMessage(caught instanceof Error ? caught.message : 'Не удалось подготовить отправку'))}>Отправить в чат</button></>}</div></>}
      </section>

      <aside className="panel home-actions"><p className="eyebrow">Быстрые действия</p><h2>Без поиска по разделам</h2>
        {canManage && <Link to={`/admin/settlements/${id}/first-snowfall`}><span>❄</span><div><strong>Первый снегопад</strong><small>Настройка, водительская ссылка и результат</small></div><b>→</b></Link>}
        <Link to={`/admin/settlements/${id}/map`}><span>⌁</span><div><strong>Карта дорог</strong><small>Приоритеты и обязательный контур</small></div><b>→</b></Link>
        <Link to={`/admin/settlements/${id}/issues`}><span>!</span><div><strong>Обращения жителей</strong><small>{openResidentIssues.length ? `${openResidentIssues.length} требуют внимания` : 'Открытых проблем нет'}</small></div><b>→</b></Link>
        <Link to={`/admin/settlements/${id}/work-sessions`}><span>↗</span><div><strong>Все выезды</strong><small>История и спорные результаты</small></div><b>→</b></Link>
        <a href={`/p/${settlement.publicSlug}`} target="_blank" rel="noreferrer"><span>◎</span><div><strong>Страница жителей</strong><small>Что очищено и когда</small></div><b>↗</b></a>
      </aside>
    </div>
  </AppShell>
}
