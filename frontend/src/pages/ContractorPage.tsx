import { useEffect, useState } from 'react'
import { api } from '../api'
import { AppShell } from '../components/AppShell'
import { Loading } from '../components/Loading'
import { MetricCard } from '../components/MetricCard'
import { StatusPill } from '../components/StatusPill'
import { formatDate, formatMoney } from '../format'
import type { ContractorSession } from '../types'

export function ContractorPage() {
  const [sessions, setSessions] = useState<ContractorSession[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')

  useEffect(() => {
    api<ContractorSession[]>('/api/contractor/work-sessions')
      .then(setSessions)
      .catch(caught => setError(caught instanceof Error ? caught.message : 'Не удалось загрузить назначенные выезды'))
      .finally(() => setLoading(false))
  }, [])

  const active = sessions.filter(item => ['PLANNED', 'ACTIVE', 'PAUSED'].includes(item.status))
  const awaitingDecision = sessions.filter(item => item.financialStatus === 'UNDER_REVIEW' || item.financialStatus === 'CLAIM_SUBMITTED')
  const approved = sessions.filter(item => item.financialStatus === 'APPROVED')
  const approvedAmount = approved.reduce((sum, item) => sum + Number(item.cost?.approvedAmountRub ?? 0), 0)
  const published = sessions.filter(item => item.resultPublished)
  const disputed = sessions.filter(item => item.coverage.some(segment => ['DISPUTED', 'REJECTED', 'SUSPECTED_SPOOFING'].includes(segment.finalStatus || segment.status || '')))

  if (loading) return <AppShell><Loading label="Загружаем назначенные выезды" /></AppShell>
  return <AppShell>
    <div className="page-head"><div><p className="eyebrow">Кабинет подрядчика</p><h1>Назначенные выезды</h1>
      <p>Здесь отображаются только ваши работы, расчётные данные и отчёты подрядчика.</p></div></div>
    {error && <div className="alert alert-error" role="alert">{error}</div>}
    <div className="metric-grid contractor-metrics">
      <MetricCard label="Назначено и в работе" value={active.length} hint="можно планировать технику и смены" tone={active.length ? 'accent' : 'default'} />
      <MetricCard label="Ожидают решения" value={awaitingDecision.length} hint="заказчик проверяет результат" tone={awaitingDecision.length ? 'warning' : 'default'} />
      <MetricCard label="Финансово одобрено" value={approved.length} hint={`на ${formatMoney(approvedAmount)}`} />
      <MetricCard label="Требуют пояснений" value={disputed.length} hint="спорные или отклонённые участки" tone={disputed.length ? 'warning' : 'default'} />
    </div>
    <section className="panel contractor-value"><p className="eyebrow">Выгода подрядчика</p><h2>Публикация результата и финансовое решение показаны отдельно</h2><p>Опубликованный отчёт подтверждает зафиксированный результат, но не означает оплату сам по себе. Финансово одобренная сумма отображается отдельным статусом.</p><small>Опубликовано результатов: {published.length}</small></section>
    <section className="panel">
      <div className="panel-head"><div><p className="eyebrow">Работы</p><h2>История назначений</h2></div><span>{sessions.length}</span></div>
      <div className="session-list">
        {sessions.map(session => <article className="session-row" key={session.id}>
          <div className="session-main"><StatusPill status={session.status} /><h3>{session.settlementName}</h3>
            <p>{session.reason}</p>{session.sessionMode === 'TEST' && <small>Тестовый выезд</small>}<small>{session.vehicleName || 'Техника не указана'} · {formatDate(session.startedAt || session.endedAt)}</small></div>
          <div className="session-cost"><strong>{formatMoney(session.cost?.approvedAmountRub ?? session.cost?.calculatedAmountRub)}</strong>
            <small>{session.coverage.filter(item => (item.finalStatus || item.status) === 'COVERED').length} участков подтверждено</small>
            <small>{session.financialStatus === 'APPROVED' ? 'Сумма финансово одобрена' : session.financialStatus === 'REJECTED' ? 'Финансовое решение отклонено' : session.financialStatus === 'CLAIM_SUBMITTED' ? 'Требование передано заказчику' : session.financialStatus === 'UNDER_REVIEW' ? 'Сумма проверяется заказчиком' : 'Финансовое требование ещё не подано'}</small>
            <small>{session.resultPublished ? 'Отчёт опубликован' : 'Отчёт ещё не опубликован'}</small></div>
        </article>)}
        {!sessions.length && <div className="empty">Назначенных выездов пока нет.</div>}
      </div>
    </section>
  </AppShell>
}
