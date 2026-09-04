import { useState } from 'react'
import { formatDate, formatDuration, formatMoney } from '../format'
import type { PublicSeasonArchiveItem, PublicSeasonSummary } from '../types'
import { MetricCard } from './MetricCard'

const adjustmentLabel: Record<string, string> = { WORK: 'Работы', MATERIAL: 'Материалы', OTHER: 'Прочее' }

function AdjustmentList({ items }: { items: PublicSeasonSummary['adjustments'] }) {
  if (!items.length) return null
  return <div className="public-adjustments"><h3>Почему итог менялся после закрытия</h3>{items.map(item => <article key={item.id}>
    <div><strong>{adjustmentLabel[item.category] || item.category}: {formatMoney(item.amountRub)}</strong><small>{formatDate(item.createdAt)}</small></div>
    <p>{item.reason}</p>{item.reversesAdjustmentId && <small>Компенсирующая отмена предыдущей корректировки</small>}
  </article>)}</div>
}

function ArchiveCard({ item }: { item: PublicSeasonArchiveItem }) {
  return <article className="public-season-card"><div><strong>{item.seasonStart} — {item.seasonEnd}</strong>
    {!item.historicalDataConfirmed && <span className="season-data-warning">Исторический снимок не восстановлен</span>}</div>
    {item.historicalDataConfirmed ? <><p>Базовый итог {formatMoney(item.baseOperationSpendRub)} · корректировки {formatMoney(item.seasonAdjustmentRub)}</p>
      <b>{formatMoney(item.totalOperationSpendRub)}{item.totalCostPerHomeRub != null ? ` · ${formatMoney(item.totalCostPerHomeRub)} на дом` : ''}</b></>
      : <p>Нулевые значения этого периода не являются подтверждённым финансовым итогом.</p>}
    <AdjustmentList items={item.adjustments} /></article>
}

export function PublicSeasonSection({ summary, archive }: { summary: PublicSeasonSummary; archive: PublicSeasonArchiveItem[] }) {
  const [showArchive, setShowArchive] = useState(false)
  return <section className="public-season-section">
    {!summary.historicalDataConfirmed && <div className="alert alert-warning">Исторический сезонный снимок не восстановлен. Показанные нули означают отсутствие подтверждённых данных, а не отсутствие расходов.</div>}
    <div className="metric-grid public-metrics season-summary">
      <MetricCard label="Опубликованных выездов" value={summary.publishedSessions} hint={summary.lastPublishedAt ? `последний: ${formatDate(summary.lastPublishedAt)}` : 'пока нет отчётов'} />
      <MetricCard label="Оплачиваемое время сезона" value={formatDuration(summary.totalBillableMinutes)} hint="по опубликованным отчётам" />
      <MetricCard label="Работы за сезон" value={formatMoney(summary.totalApprovedAmountRub)} hint="утверждённая стоимость техники" />
      <MetricCard label="Материалы за сезон" value={formatMoney(summary.totalMaterialAmountRub)} hint="соль, реагенты, вывоз и прочие позиции" />
      {summary.seasonAdjustmentRub !== 0 && <MetricCard label="Корректировки после закрытия" value={formatMoney(summary.seasonAdjustmentRub)} hint="согласованные компенсирующие записи" />}
      <MetricCard label="Общий расход сезона" value={formatMoney(summary.totalOperationSpendRub)} hint={summary.totalCostPerHomeRub ? `${formatMoney(summary.totalCostPerHomeRub)} на дом по числу домов в снимке` : 'без расчёта на дом'} tone="accent" />
      <MetricCard label="Расчётная стоимость работ" value={formatMoney(summary.totalCalculatedAmountRub)} hint="до ручных решений; без материалов" />
    </div>
    <AdjustmentList items={summary.adjustments} />
    {!!archive.length && <div className="public-season-archive"><button className="button button-ghost" onClick={() => setShowArchive(value => !value)}>{showArchive ? 'Скрыть прошлые сезоны' : `Архив сезонов (${archive.length})`}</button>
      {showArchive && <div className="history-grid">{archive.map(item => <ArchiveCard key={item.seasonBudgetId} item={item} />)}</div>}</div>}
  </section>
}
