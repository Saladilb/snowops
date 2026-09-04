import { useMemo, useState } from 'react'
import { formatDate, formatMoney } from '../../format'
import type { WorkSession } from '../../types'

export function SessionReviewForm({ session, disabled, onSubmit }: {
  session: WorkSession
  disabled: boolean
  onSubmit: (body: unknown) => Promise<void>
}) {
  const calculated = Math.round(session.cost?.calculatedAmountRub || 0)
  const [claimed, setClaimed] = useState(session.cost?.contractorClaimedAmountRub ?? calculated)
  const [approved, setApproved] = useState(session.cost?.approvedAmountRub ?? calculated)
  const [approvalStatus, setApprovalStatus] = useState(session.cost?.approvalStatus === 'ADJUSTED' ? 'ADJUSTED' : session.cost?.approvalStatus === 'REJECTED' ? 'REJECTED' : 'APPROVED')
  const [adminComment, setAdminComment] = useState(session.adminComment || 'Данные GPS, покрытие и расчёт проверены ответственным.')
  const [publicComment, setPublicComment] = useState(session.publicComment || 'Отчёт проверен ответственным лицом.')
  const [adjustmentReason, setAdjustmentReason] = useState(session.cost?.adjustmentReason || '')
  const [forceCloseDriverInput, setForceCloseDriverInput] = useState(false)
  const [driverInputCloseReason, setDriverInputCloseReason] = useState('Проверка выполнена до подтверждения телефона; ответственный осознанно закрывает окно догрузки.')

  const graceExpired = useMemo(() => Boolean(session.driverInputDeadlineAt && Date.parse(session.driverInputDeadlineAt) <= Date.now()), [session.driverInputDeadlineAt])
  const driverInputReady = session.status === 'REVIEWED' || Boolean(session.driverSyncConfirmedAt || session.driverInputClosedAt || graceExpired)
  const forceReasonRequired = !driverInputReady && forceCloseDriverInput
  const reviewBlocked = !driverInputReady && (!forceCloseDriverInput || !driverInputCloseReason.trim())

  return <form className="panel review-form" onSubmit={event => {
    event.preventDefault()
    if (reviewBlocked) return
    void onSubmit({
      adminComment,
      publicComment,
      contractorClaimedAmountRub: claimed,
      approvedAmountRub: approvalStatus === 'REJECTED' ? null : approved,
      approvalStatus,
      adjustmentReason: approvalStatus === 'ADJUSTED' ? adjustmentReason.trim() : null,
      forceCloseDriverInput: !driverInputReady && forceCloseDriverInput,
      driverInputCloseReason: !driverInputReady && forceCloseDriverInput ? driverInputCloseReason.trim() : null,
      expectedVersion: session.version,
    })
  }}>
    <div className="panel-head"><div><p className="eyebrow">Проверка ответственным</p><h2>Сверка времени и денег</h2></div><span>{formatMoney(session.cost?.calculatedAmountRub)}</span></div>
    <section className={`driver-input-review ${driverInputReady ? 'ready' : 'waiting'}`}>
      <b>{session.driverSyncConfirmedAt ? 'Телефон подтвердил полную синхронизацию' : session.driverInputClosedAt ? 'Приём данных уже закрыт' : graceExpired ? 'Окно догрузки истекло' : 'Телефон ещё не подтвердил синхронизацию'}</b>
      <p>{session.driverSyncReportedAt ? `Последний отчёт телефона: GPS — ${session.driverPendingGpsCount}, медиа — ${session.driverPendingMediaCount}.` : 'Телефон ещё не сообщил состояние локальных очередей.'}
        {session.driverInputDeadlineAt && ` Окно догрузки до ${formatDate(session.driverInputDeadlineAt, session.settlementTimezone)}.`}</p>
      {!driverInputReady && <>
        <label className="check-field"><input type="checkbox" checked={forceCloseDriverInput} onChange={event => setForceCloseDriverInput(event.target.checked)} /><span>Принудительно закрыть приём данных и продолжить проверку</span></label>
        {forceCloseDriverInput && <label className="field-wide">Причина досрочного закрытия<textarea required={forceReasonRequired} rows={3} maxLength={1000} value={driverInputCloseReason} onChange={event => setDriverInputCloseReason(event.target.value)} /></label>}
        <p className="alert alert-warning">После принудительного закрытия сервер не примет оставшиеся GPS и медиа. Убедитесь, что recovery-пакет сохранён, если данные ещё есть на телефоне.</p>
      </>}
    </section>
    <div className="review-grid"><label>Заявлено подрядчиком, ₽<input type="number" min="0" value={claimed} onChange={event => setClaimed(Number(event.target.value))} /></label>
      <label>Утверждено, ₽<input type="number" min="0" max="1000000000" value={approvalStatus === 'REJECTED' ? '' : approved} disabled={approvalStatus === 'REJECTED'} required={approvalStatus !== 'REJECTED'} onChange={event => setApproved(Number(event.target.value))} /></label>
      <label>Результат<select value={approvalStatus} onChange={event => setApprovalStatus(event.target.value)}><option value="APPROVED">Утверждено</option><option value="ADJUSTED">Скорректировано</option><option value="REJECTED">Отклонено</option></select></label>
      {approvalStatus === 'ADJUSTED' && <label className="field-wide">Причина корректировки суммы<textarea required rows={2} value={adjustmentReason} onChange={event => setAdjustmentReason(event.target.value)} placeholder="Например: 35 минут простоя не оплачиваются по договорённости" /></label>}
      <label className="field-wide">Внутренний комментарий<textarea rows={2} value={adminComment} onChange={event => setAdminComment(event.target.value)} /></label>
      <label className="field-wide">Комментарий жителям<textarea rows={2} value={publicComment} onChange={event => setPublicComment(event.target.value)} /></label></div>
    <button className="button button-primary" disabled={disabled || reviewBlocked}>{disabled ? 'Сохраняем…' : reviewBlocked ? 'Ожидается синхронизация телефона' : 'Сохранить проверку'}</button>
  </form>
}
