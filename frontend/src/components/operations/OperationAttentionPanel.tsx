import type { FinancialDispute, OperationIncident, OperationSessionSummary, WorkOperation } from '../../types'

interface AttentionItem {
  key: string
  tone: 'danger' | 'warning' | 'info'
  title: string
  detail: string
}

export function OperationAttentionPanel({ operation, sessions, incidents, disputes }: {
  operation: WorkOperation
  sessions: OperationSessionSummary[]
  incidents: OperationIncident[]
  disputes: FinancialDispute[]
}) {
  const items: AttentionItem[] = []
  const realSessions = sessions.filter(item => item.sessionMode !== 'TEST')
  const realSessionIds = new Set(realSessions.map(item => item.id))
  const activeSessions = realSessions.filter(item => item.status === 'ACTIVE' || item.status === 'PAUSED').length
  const plannedSessions = realSessions.filter(item => item.status === 'PLANNED' && !item.correctiveParentSessionId).length
  const plannedCorrective = realSessions.filter(item => item.status === 'PLANNED' && item.correctiveParentSessionId).length
  const awaitingDriverSync = realSessions.filter(item => item.status === 'COMPLETED' && !item.driverSyncConfirmedAt && !item.driverInputClosedAt
    && (!item.driverInputDeadlineAt || Date.parse(item.driverInputDeadlineAt) > Date.now())).length
  const awaitingReview = realSessions.filter(item => item.status === 'COMPLETED'
    && (item.driverSyncConfirmedAt || item.driverInputClosedAt
      || item.driverInputDeadlineAt && Date.parse(item.driverInputDeadlineAt) <= Date.now())).length
  const awaitingPublication = realSessions.filter(item => item.status === 'REVIEWED').length
  const openIncidents = incidents.filter(item => item.status === 'OPEN' && (!item.workSessionId || realSessionIds.has(item.workSessionId))).length
  const openDisputes = disputes.filter(item => realSessionIds.has(item.workSessionId)
    && (item.status === 'OPEN' || item.status === 'PENDING_SECOND_APPROVAL')).length
  const forecast = operation.totalForecastAmountRub ?? operation.effectiveForecastAmountRub ?? operation.calculatedAmountRub

  if (!operation.weatherEventId) items.push({
    key: 'weather', tone: 'warning', title: 'Нет погодного основания',
    detail: 'Перед публикацией привяжите подтверждённое погодное событие или явно зафиксируйте причину выезда без него.',
  })
  if (!sessions.length) items.push({
    key: 'sessions', tone: 'info', title: 'Не добавлена техника',
    detail: 'Создайте хотя бы один выезд и назначьте план дорог, подрядчика и машину.',
  })
  if (plannedSessions) items.push({
    key: 'planned', tone: 'info', title: `Ожидают запуска: ${plannedSessions}`,
    detail: 'Передайте водителю актуальную ссылку, проверьте технику и запустите выезд после принятия согласия.',
  })
  if (activeSessions) items.push({
    key: 'active', tone: 'info', title: `Сейчас выполняется: ${activeSessions}`,
    detail: 'Следите за GPS и незавершёнными паузами до закрытия операции.',
  })
  if (plannedCorrective) items.push({
    key: 'corrective', tone: 'warning', title: `Запланированы корректирующие выезды: ${plannedCorrective}`,
    detail: 'Исходная работа уже завершена, но замечания ещё не устранены. Назначьте водителя и доведите повторный проход до проверки.',
  })
  if (awaitingDriverSync) items.push({
    key: 'driver-sync', tone: 'warning', title: `Ожидается синхронизация телефонов: ${awaitingDriverSync}`,
    detail: 'Не закрывайте проверку, пока телефон не подтвердит пустую очередь либо ответственный явно не закроет окно догрузки.',
  })
  if (awaitingReview) items.push({
    key: 'review', tone: 'warning', title: `Ожидают проверки: ${awaitingReview}`,
    detail: 'Проверьте покрытие, предупреждения качества и расчёт стоимости каждого завершённого выезда.',
  })
  if (awaitingPublication) items.push({
    key: 'publication', tone: 'info', title: `После административной проверки: ${awaitingPublication}`,
    detail: 'Проверьте, завершено ли финансовое решение и второе подтверждение. После этого опубликуйте отчёт либо зафиксируйте причину задержки.',
  })
  if (openIncidents) items.push({
    key: 'incidents', tone: 'danger', title: `Открытые инциденты: ${openIncidents}`,
    detail: 'Операцию нельзя считать полностью закрытой, пока причины и решения по инцидентам не зафиксированы.',
  })
  if (openDisputes) items.push({
    key: 'disputes', tone: 'danger', title: `Финансовые споры: ${openDisputes}`,
    detail: 'Итоговая сумма и публикация требуют завершённого финансового решения.',
  })
  if (operation.unpricedMaterials > 0) items.push({
    key: 'unpriced-materials', tone: 'warning', title: `Материалы без стоимости: ${operation.unpricedMaterials}`,
    detail: 'Общий прогноз пока неполный. Укажите цену или итоговую сумму для каждого материала и вывоза.',
  })
  if (operation.slaBreached) items.push({
    key: 'sla', tone: 'danger', title: 'SLA выезда нарушено',
    detail: `Фактическая реакция — ${operation.actualResponseMinutes ?? 'не определена'} мин при нормативе ${operation.responseSlaMinutes ?? 'не задан'} мин.`,
  })
  if (operation.plannedBudgetRub != null && forecast != null && forecast > operation.plannedBudgetRub) items.push({
    key: 'budget', tone: 'danger', title: 'Прогноз превышает плановый бюджет',
    detail: `Прогнозное превышение составляет ${(forecast - operation.plannedBudgetRub).toLocaleString('ru-RU')} ₽. Утверждено ${operation.approvedSessions} из ${operation.costedSessions} рассчитанных выездов.`,
  })

  if (!items.length) return <section className="operation-attention operation-attention-ok" aria-label="Готовность операции">
    <b>Критичных незавершённых действий нет</b>
    <p>Операция не содержит открытых инцидентов, споров, нарушений SLA или незавершённых выездов.</p>
  </section>

  return <section className="operation-attention" aria-label="Что требует внимания">
    <div><p className="eyebrow">Следующие действия</p><h2>Что требует внимания</h2></div>
    <div className="operation-attention-list">{items.map(item => <article key={item.key} className={`operation-attention-item ${item.tone}`}>
      <b>{item.title}</b><p>{item.detail}</p>
    </article>)}</div>
  </section>
}
