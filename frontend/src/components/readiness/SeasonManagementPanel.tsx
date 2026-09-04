import { useEffect, useState, type FormEvent } from 'react'
import { api, post } from '../../api'
import { formatDate, formatMoney } from '../../format'
import type { SeasonAdjustment, SeasonBudget } from '../../types'

const labels: Record<string, string> = { DRAFT: 'Черновик', ACTIVE: 'Активен', CLOSED: 'Закрыт' }
const adjustmentLabels = { WORK: 'Работы', MATERIAL: 'Материалы', OTHER: 'Прочее' } as const
const adjustmentStatus = { PENDING_APPROVAL: 'Ожидает второго согласования', APPROVED: 'Согласована', REJECTED: 'Отклонена' } as const

export function SeasonManagementPanel({ settlementId, seasons, busy, run }: {
  settlementId: string; seasons: SeasonBudget[]; busy: string
  run: (key: string, action: () => Promise<unknown>) => Promise<void>
}) {
  const now = new Date(); const year = now.getUTCFullYear()
  const [start, setStart] = useState(`${year}-10-01`); const [end, setEnd] = useState(`${year + 1}-04-30`)
  const [budgetRub, setBudgetRub] = useState(''); const [closeReason, setCloseReason] = useState('Сезон завершён, итоговые данные проверены')
  const [adjustments, setAdjustments] = useState<Record<string, SeasonAdjustment[]>>({}); const [adjustmentError, setAdjustmentError] = useState('')
  const [adjustmentSeason, setAdjustmentSeason] = useState(''); const [category, setCategory] = useState<'WORK' | 'MATERIAL' | 'OTHER'>('OTHER')
  const [amountRub, setAmountRub] = useState(''); const [reason, setReason] = useState(''); const [publicExplanation, setPublicExplanation] = useState(''); const [referenceText, setReferenceText] = useState('')
  const [reversesAdjustmentId, setReversesAdjustmentId] = useState<string | null>(null); const [reviewReason, setReviewReason] = useState('Проверено вторым администратором')

  const loadAdjustments = async () => {
    setAdjustmentError('')
    try {
      const entries = await Promise.all(seasons.filter(item => item.status === 'CLOSED').map(async item => [
        item.id, await api<SeasonAdjustment[]>(`/api/season-budgets/${item.id}/adjustments`),
      ] as const))
      setAdjustments(Object.fromEntries(entries))
    } catch (caught) { setAdjustmentError(caught instanceof Error ? caught.message : 'Не удалось загрузить корректировки') }
  }
  useEffect(() => { void loadAdjustments() }, [seasons])

  const submit = (event: FormEvent) => { event.preventDefault(); void run('season-create', () => post('/api/season-budgets', {
    settlementId, seasonStart: start, seasonEnd: end, budgetRub: Number(budgetRub || 0), warningThresholdPercent: 80,
  })) }
  const submitAdjustment = (event: FormEvent) => { event.preventDefault(); if (!adjustmentSeason) return
    void run(`season-adjustment-${adjustmentSeason}`, async () => {
      await post(`/api/season-budgets/${adjustmentSeason}/adjustments`, {
        category, amountRub: Number(amountRub), reason, publicExplanation, referenceText: referenceText || null, reversesAdjustmentId,
      })
      setAmountRub(''); setReason(''); setPublicExplanation(''); setReferenceText(''); setReversesAdjustmentId(null); await loadAdjustments()
    }) }
  const review = (seasonId: string, entry: SeasonAdjustment, status: 'APPROVED' | 'REJECTED') => void run(`season-review-${entry.id}`, async () => {
    await post(`/api/season-budgets/${seasonId}/adjustments/${entry.id}/review`, { status, reason: reviewReason })
    await loadAdjustments()
  })
  const reverse = (seasonId: string, entry: SeasonAdjustment) => {
    setAdjustmentSeason(seasonId); setCategory(entry.category); setAmountRub(String(-Number(entry.amountRub)))
    setReason(`Отмена корректировки от ${formatDate(entry.createdAt)}: ${entry.reason}`); setPublicExplanation(`Отмена корректировки: ${entry.publicExplanation}`); setReferenceText(entry.referenceText || '')
    setReversesAdjustmentId(entry.id)
  }

  return <section className="panel"><div className="panel-head"><div><p className="eyebrow">Сезоны</p><h2>Закрываемые финансовые периоды</h2></div><span>{seasons.length}</span></div>
    <form className="form-grid compact-form" onSubmit={submit}><label>Начало<input type="date" value={start} onChange={e => setStart(e.target.value)} required /></label>
      <label>Окончание<input type="date" value={end} onChange={e => setEnd(e.target.value)} required /></label>
      <label>Бюджет, ₽<input type="number" min="0" value={budgetRub} onChange={e => setBudgetRub(e.target.value)} required /></label>
      <button className="button button-secondary" disabled={!!busy}>Создать черновик</button></form>
    <label>Причина закрытия активного сезона<input value={closeReason} onChange={e => setCloseReason(e.target.value)} maxLength={2000} /></label>
    {adjustmentError && <div className="alert alert-error">Финансовые корректировки не загружены: {adjustmentError}</div>}
    <div className="settings-list">{seasons.map(item => <article className="settings-card" key={item.id}><div><strong>{item.seasonStart} — {item.seasonEnd}</strong>
      <p>{labels[item.status] || item.status} · бюджет {formatMoney(item.budgetRub)} · базовый итог {formatMoney(item.approvedSpentRub)}</p>
      {item.status === 'CLOSED' && <p>Согласованные корректировки {formatMoney(item.adjustmentTotalRub)} · эффективный итог {formatMoney(item.effectiveSpentRub)}{item.closeSnapshot?.homesCountSnapshot ? ` · домов в снимке ${item.closeSnapshot.homesCountSnapshot}` : ''}</p>}
      {item.closeSnapshot?.source === 'MIGRATED_UNAVAILABLE' && <p className="alert alert-warning">Исторический снимок не восстановлен. Нулевые значения не являются подтверждённым итогом.</p>}
      {item.closeReason && <small>{item.closeReason}</small>}
      {(adjustments[item.id] || []).map(entry => <div className={`adjustment-row adjustment-${entry.status.toLowerCase()}`} key={entry.id}><small>{formatDate(entry.createdAt)} · {adjustmentLabels[entry.category]} · {formatMoney(entry.amountRub)} · {entry.reason}</small>
        <small>Публично: {entry.publicExplanation}</small>
        <small>{adjustmentStatus[entry.status]}{entry.reviewedBy ? ` · ${entry.reviewedBy}` : ''}{entry.reviewReason ? ` · ${entry.reviewReason}` : ''}</small>
        {entry.splitGuardTriggered && <small className="alert alert-warning">Второе согласование включено накопительным anti-splitting правилом: ранее в сезоне {formatMoney(entry.approvalScopeExposureRub)} при пороге {formatMoney(entry.approvalThresholdRub || 0)}.</small>}
        <div className="head-actions">{entry.status === 'PENDING_APPROVAL' && <><button className="button button-secondary" disabled={!!busy || !reviewReason.trim()} onClick={() => review(item.id, entry, 'APPROVED')}>Согласовать</button><button className="button button-danger" disabled={!!busy || !reviewReason.trim()} onClick={() => review(item.id, entry, 'REJECTED')}>Отклонить</button></>}
          {entry.status === 'APPROVED' && !entry.reversesAdjustmentId && <button className="button button-ghost" disabled={!!busy} onClick={() => reverse(item.id, entry)}>Создать отменяющую запись</button>}</div></div>)}</div><div className="head-actions">
        {item.status === 'DRAFT' && <button className="button button-primary" disabled={!!busy} onClick={() => void run(`season-${item.id}`, () => post(`/api/season-budgets/${item.id}/activate?expectedVersion=${item.version}`))}>Активировать</button>}
        {item.status === 'ACTIVE' && <button className="button button-danger" disabled={!!busy || !closeReason.trim()} onClick={() => void run(`season-${item.id}`, () => post(`/api/season-budgets/${item.id}/close`, { reason: closeReason, expectedVersion: item.version }))}>Закрыть сезон</button>}
        {item.status === 'CLOSED' && <><button className="button button-secondary" disabled={!!busy} onClick={() => { setAdjustmentSeason(item.id); setReversesAdjustmentId(null) }}>Добавить корректировку</button>
          <button className="button button-secondary" disabled={!!busy} onClick={() => void run(`season-copy-${item.id}`, () => post(`/api/season-budgets/${item.id}/copy`, { seasonStart: start, seasonEnd: end, budgetRub: Number(budgetRub || item.budgetRub), warningThresholdPercent: item.warningThresholdPercent }))}>Копировать параметры</button></>}
      </div></article>)}</div>
    {adjustmentSeason && <form className="form-grid" onSubmit={submitAdjustment}><h3>{reversesAdjustmentId ? 'Отменяющая запись' : 'Компенсирующая запись закрытого сезона'}</h3>
      <p className="muted">Крупная сумма потребует решения второго администратора и не войдёт в итог до согласования.</p>
      <label>Категория<select value={category} onChange={e => setCategory(e.target.value as typeof category)} disabled={!!reversesAdjustmentId}><option value="WORK">Работы</option><option value="MATERIAL">Материалы</option><option value="OTHER">Прочее</option></select></label>
      <label>Сумма, ₽<input type="number" step="0.01" value={amountRub} onChange={e => setAmountRub(e.target.value)} required readOnly={!!reversesAdjustmentId} /></label>
      <label>Внутренняя причина<input value={reason} onChange={e => setReason(e.target.value)} required maxLength={2000} /></label>
      <label>Публичное объяснение<input value={publicExplanation} onChange={e => setPublicExplanation(e.target.value)} required maxLength={1000} /></label>
      <label>Основание/документ<input value={referenceText} onChange={e => setReferenceText(e.target.value)} maxLength={1000} /></label>
      <button className="button button-primary" disabled={!!busy || !reason.trim() || !publicExplanation.trim() || !amountRub}>Зафиксировать</button>
      <button type="button" className="button button-ghost" onClick={() => { setAdjustmentSeason(''); setReversesAdjustmentId(null) }}>Отмена</button></form>}
    <label>Комментарий второго согласования<input value={reviewReason} onChange={e => setReviewReason(e.target.value)} maxLength={2000} /></label>
  </section>
}
