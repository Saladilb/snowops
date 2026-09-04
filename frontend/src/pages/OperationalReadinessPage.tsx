import { useCallback, useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { api } from '../api'
import { AppShell } from '../components/AppShell'
import { Loading } from '../components/Loading'
import { SeasonManagementPanel } from '../components/readiness/SeasonManagementPanel'
import { NotificationManagementPanel } from '../components/readiness/NotificationManagementPanel'
import { RecoveryManagementPanel } from '../components/readiness/RecoveryManagementPanel'
import { canManageSettlement } from '../permissions'
import type { NotificationDelivery, NotificationQueueSummary, NotificationTarget, Onboarding, AuthUser, RecoveryPackage, SeasonBudget, Settlement } from '../types'

export function OperationalReadinessPage() {
  const { id = '' } = useParams()
  const [settlement, setSettlement] = useState<Settlement | null>(null)
  const [user, setUser] = useState<AuthUser | null>(null)
  const [onboarding, setOnboarding] = useState<Onboarding | null>(null)
  const [seasons, setSeasons] = useState<SeasonBudget[]>([])
  const [targets, setTargets] = useState<NotificationTarget[]>([])
  const [deliveries, setDeliveries] = useState<NotificationDelivery[]>([])
  const [deliverySummary, setDeliverySummary] = useState<NotificationQueueSummary | null>(null)
  const [recoveries, setRecoveries] = useState<RecoveryPackage[]>([])
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(true)
  const [busy, setBusy] = useState('')

  const load = useCallback(async () => {
    if (!id) return
    setError('')
    try {
      const [settlementData, onboardingData, seasonData, authUser] = await Promise.all([
        api<Settlement>(`/api/settlements/${id}`),
        api<Onboarding>(`/api/settlements/${id}/onboarding`),
        api<SeasonBudget[]>(`/api/settlements/${id}/season-budgets`),
        api<AuthUser>('/api/auth/me'),
      ])
      setSettlement(settlementData); setOnboarding(onboardingData); setSeasons(seasonData); setUser(authUser)
      if (canManageSettlement(authUser, settlementData)) {
        const [targetData, deliveryData, deliverySummaryData, recoveryData] = await Promise.all([
          api<NotificationTarget[]>(`/api/settlements/${id}/notification-targets`),
          api<NotificationDelivery[]>(`/api/settlements/${id}/notification-deliveries?limit=200`),
          api<NotificationQueueSummary>(`/api/settlements/${id}/notification-deliveries/summary`),
          api<RecoveryPackage[]>(`/api/settlements/${id}/recovery-packages?status=QUARANTINED&limit=100`),
        ])
        setTargets(targetData); setDeliveries(deliveryData); setDeliverySummary(deliverySummaryData); setRecoveries(recoveryData)
      } else {
        setTargets([]); setDeliveries([]); setDeliverySummary(null); setRecoveries([])
      }
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Не удалось загрузить готовность посёлка')
    } finally { setLoading(false) }
  }, [id])
  useEffect(() => { void load() }, [load])

  const run = async (key: string, action: () => Promise<unknown>) => {
    setBusy(key); setError('')
    try { await action(); await load() }
    catch (caught) { setError(caught instanceof Error ? caught.message : 'Действие не выполнено') }
    finally { setBusy('') }
  }

  if (loading) return <AppShell><Loading label="Проверяем готовность" /></AppShell>
  if (!settlement || !onboarding) return <AppShell><div className="alert alert-error">{error || 'Посёлок не найден'}</div></AppShell>

  const canManage = canManageSettlement(user, settlement)

  return <AppShell settlementName={settlement.name} settlementId={settlement.id}>
    <div className="page-head"><div><p className="eyebrow">Подготовка к эксплуатации</p><h1>Готовность {settlement.name}</h1>
      <p>Обязательные настройки, сезоны, уведомления и восстановление данных водителя.</p></div>
      <button className="button button-ghost" onClick={() => void load()} disabled={!!busy}>Обновить</button></div>
    {error && <div className="alert alert-error">{error}</div>}

    <section className="panel readiness-summary">
      <div className="panel-head"><div><p className="eyebrow">Onboarding</p><h2>{onboarding.completedSteps}/{onboarding.totalSteps} шагов</h2></div>
        <span>{onboarding.readyForRealOperation ? 'Готов к реальному выезду' : onboarding.readyForTestRun ? 'Готов к тесту' : 'Требуется настройка'}</span></div>
      <div className="checklist-grid">{onboarding.steps.map(step => <article key={step.key} className={step.complete ? 'checklist-item done' : 'checklist-item'}>
        <strong>{step.complete ? '✓' : step.blocking ? '!' : '•'} {step.title}</strong><p>{step.detail}</p><Link className="text-link" to={step.actionPath}>Открыть →</Link>
      </article>)}</div>
      {onboarding.quarantinedRecoveryPackages > 0 && <p className="alert alert-warning">Recovery-пакетов в карантине: {onboarding.quarantinedRecoveryPackages}.</p>}
    </section>

    {canManage ? <>
      <SeasonManagementPanel settlementId={id} seasons={seasons} busy={busy} run={run} />
      <NotificationManagementPanel settlementId={id} targets={targets} deliveries={deliveries} summary={deliverySummary} busy={busy} run={run} />
      <RecoveryManagementPanel settlementId={id} packages={recoveries} busy={busy} run={run} />
    </> : <section className="panel"><p className="muted">Управление сезонами, уведомлениями и recovery доступно администратору посёлка.</p></section>}
  </AppShell>
}
