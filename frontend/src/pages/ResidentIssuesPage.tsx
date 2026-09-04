import { useEffect, useMemo, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { api, patch, post } from '../api'
import { AppShell } from '../components/AppShell'
import { Loading } from '../components/Loading'
import { formatDate, formatMoney } from '../format'
import type { BillingMode, Contractor, ResidentIssue, ResidentIssueStatus, ResidentRepeatRunPreview, Settlement, Vehicle, WeatherEvent } from '../types'

const typeLabels: Record<string, string> = {
  NOT_CLEANED: 'Улица не очищена', SNOW_BANK: 'Снежный вал', BLOCKED_ACCESS: 'Проезд заблокирован',
  SLIPPERY: 'Скользкий участок', PROPERTY_DAMAGE: 'Повреждение имущества', OTHER: 'Другая проблема',
}
const statusLabels: Record<ResidentIssueStatus, string> = {
  NEW: 'Получено', CONFIRMED: 'Подтверждено', PLANNED: 'Целевой выезд назначен',
  IN_PROGRESS: 'Исправляется', RESOLVED: 'Устранено', REJECTED: 'Не подтверждено', DUPLICATE: 'Объединено',
}
const billingLabels: Record<BillingMode, string> = {
  HOURLY: 'Почасовой', FIXED: 'Фиксированный', HOURLY_WITH_FIXED_FEE: 'Почасовой + фиксированная часть',
}

export function ResidentIssuesPage() {
  const { id = '' } = useParams()
  const [settlement, setSettlement] = useState<Settlement | null>(null)
  const [issues, setIssues] = useState<ResidentIssue[]>([])
  const [vehicles, setVehicles] = useState<Vehicle[]>([])
  const [contractors, setContractors] = useState<Contractor[]>([])
  const [weather, setWeather] = useState<WeatherEvent[]>([])
  const [busy, setBusy] = useState('')
  const [message, setMessage] = useState('')
  const [decisionIssue, setDecisionIssue] = useState<ResidentIssue | null>(null)
  const [decisionStatus, setDecisionStatus] = useState<'CONFIRMED' | 'RESOLVED' | 'REJECTED'>('CONFIRMED')
  const [decisionComment, setDecisionComment] = useState('')
  const [publicDecisionComment, setPublicDecisionComment] = useState('')
  const [publicDescription, setPublicDescription] = useState('')
  const [publishPhoto, setPublishPhoto] = useState(false)
  const [publicationIssue, setPublicationIssue] = useState<ResidentIssue | null>(null)
  const [publicationDescription, setPublicationDescription] = useState('')
  const [publicationResolution, setPublicationResolution] = useState('')
  const [publicationPhoto, setPublicationPhoto] = useState(false)
  const [repeatIssue, setRepeatIssue] = useState<ResidentIssue | null>(null)
  const [vehicleId, setVehicleId] = useState('')
  const [contractorId, setContractorId] = useState('')
  const [weatherEventId, setWeatherEventId] = useState('')
  const [sessionMode, setSessionMode] = useState<'REAL' | 'TEST'>('REAL')
  const [tariffInputMode, setTariffInputMode] = useState<'AUTO' | 'MANUAL'>('AUTO')
  const [billingMode, setBillingMode] = useState<BillingMode>('HOURLY')
  const [hourlyRateRub, setHourlyRateRub] = useState('')
  const [fixedFeeRub, setFixedFeeRub] = useState('')
  const [minBillableMinutes, setMinBillableMinutes] = useState('')
  const [roundingMinutes, setRoundingMinutes] = useState('')
  const [driverName, setDriverName] = useState('')
  const [tariffPreview, setTariffPreview] = useState<ResidentRepeatRunPreview | null>(null)
  const [tariffConfirmed, setTariffConfirmed] = useState(false)

  const load = () => Promise.all([
    api<Settlement>(`/api/settlements/${id}`),
    api<ResidentIssue[]>(`/api/settlements/${id}/resident-issues?limit=250`),
    api<Vehicle[]>(`/api/settlements/${id}/vehicles`),
    api<Contractor[]>(`/api/settlements/${id}/contractors`),
    api<WeatherEvent[]>(`/api/settlements/${id}/weather-events`),
  ]).then(([object, values, vehicleValues, contractorValues, weatherValues]) => {
    setSettlement(object); setIssues(values); setVehicles(vehicleValues.filter(item => item.active))
    setContractors(contractorValues); setWeather(weatherValues)
  }).catch(caught => setMessage(caught instanceof Error ? caught.message : 'Не удалось загрузить обращения'))

  useEffect(() => { void load() }, [id])
  const open = useMemo(() => issues.filter(issue => ['NEW', 'CONFIRMED', 'PLANNED', 'IN_PROGRESS'].includes(issue.status)), [issues])
  const invalidateTariff = () => { setTariffPreview(null); setTariffConfirmed(false) }

  const update = async (issue: ResidentIssue, status: ResidentIssueStatus) => {
    if ((status === 'RESOLVED' || status === 'REJECTED') && decisionComment.trim().length < 3) {
      setMessage('Добавьте внутренний комментарий минимум из трёх символов.'); return
    }
    if ((status === 'RESOLVED' || status === 'REJECTED') && publicDecisionComment.trim().length < 3) {
      setMessage('Подготовьте отдельный обезличенный ответ жителю минимум из трёх символов.'); return
    }
    if (status === 'CONFIRMED' && publicDescription.trim().length < 3) {
      setMessage('Подготовьте обезличенный публичный текст минимум из трёх символов.'); return
    }
    setBusy(issue.id); setMessage('')
    try {
      const result = await patch<ResidentIssue>(`/api/resident-issues/${issue.id}`, {
        status, resolutionComment: decisionComment.trim() || undefined,
        publicResolutionComment: ['RESOLVED', 'REJECTED'].includes(status) ? publicDecisionComment.trim() : undefined,
        publicDescription: status === 'CONFIRMED' ? publicDescription.trim() : undefined,
        publishPhoto: status === 'CONFIRMED' ? publishPhoto : undefined, expectedVersion: issue.version,
      })
      setIssues(current => current.map(item => item.id === result.id ? result : item))
      setMessage(`Обращение ${result.publicCode}: ${statusLabels[result.status]}.`)
      setDecisionIssue(null); setDecisionComment(''); setPublicDecisionComment(''); setPublicDescription(''); setPublishPhoto(false)
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось изменить обращение') }
    finally { setBusy('') }
  }

  const openModeration = (issue: ResidentIssue) => {
    setDecisionIssue(issue); setDecisionStatus('CONFIRMED'); setPublicDescription(issue.publicDescription || issue.description)
    setPublishPhoto(issue.publicPhotoVisible); setDecisionComment(''); setPublicDecisionComment('')
  }
  const openDecision = (issue: ResidentIssue, status: 'RESOLVED' | 'REJECTED') => {
    setDecisionIssue(issue); setDecisionStatus(status); setDecisionComment(issue.resolutionComment || '')
    setPublicDecisionComment(issue.publicResolutionComment || ''); setPublicDescription(issue.publicDescription || '')
    setPublishPhoto(issue.publicPhotoVisible)
  }
  const openPublicationReview = (issue: ResidentIssue) => {
    setPublicationIssue(issue); setPublicationDescription(issue.publicDescription || (issue.status === 'REJECTED' ? '' : issue.description))
    setPublicationResolution(issue.publicResolutionComment || ''); setPublicationPhoto(issue.publicPhotoVisible)
  }
  const savePublicationReview = async () => {
    if (!publicationIssue) return
    if (publicationIssue.status !== 'REJECTED' && publicationDescription.trim().length < 3) {
      setMessage('Подготовьте обезличенный публичный текст минимум из трёх символов.'); return
    }
    if (['RESOLVED', 'REJECTED'].includes(publicationIssue.status) && publicationResolution.trim().length < 3) {
      setMessage('Подготовьте обезличенный публичный ответ минимум из трёх символов.'); return
    }
    setBusy(publicationIssue.id); setMessage('')
    try {
      const result = await patch<ResidentIssue>(`/api/resident-issues/${publicationIssue.id}/publication-review`, {
        publicDescription: publicationDescription.trim() || undefined,
        publicResolutionComment: publicationResolution.trim() || undefined,
        publishPhoto: publicationPhoto, expectedVersion: publicationIssue.version,
      })
      setIssues(current => current.map(item => item.id === result.id ? result : item))
      setPublicationIssue(null); setMessage(`Публичная версия ${result.publicCode} проверена.`)
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось проверить публичную версию') }
    finally { setBusy('') }
  }

  const openRepeat = (issue: ResidentIssue) => {
    setRepeatIssue(issue)
    const suggestedVehicle = issue.linkedVehicleId ? vehicles.find(item => item.id === issue.linkedVehicleId) : undefined
    setVehicleId(suggestedVehicle?.id || ''); setContractorId(issue.linkedContractorId || suggestedVehicle?.contractorId || '')
    setWeatherEventId(issue.linkedWeatherEventId || '')
    setSessionMode(settlement?.productMode === 'FIRST_SNOWFALL' ? (issue.linkedSessionMode || 'TEST') : 'REAL')
    setTariffInputMode('AUTO'); setBillingMode('HOURLY'); setHourlyRateRub(''); setFixedFeeRub('')
    setMinBillableMinutes(''); setRoundingMinutes(''); setDriverName(issue.linkedDriverName || '')
    invalidateTariff()
  }
  const repeatPayload = (confirmed: boolean) => ({
    vehicleId, contractorId: contractorId || undefined, weatherEventId: weatherEventId || undefined,
    sessionMode, hourlyRateRub: tariffInputMode === 'MANUAL' && hourlyRateRub !== '' ? Number(hourlyRateRub) : undefined,
    billingMode: tariffInputMode === 'MANUAL' ? billingMode : undefined,
    fixedFeeRub: tariffInputMode === 'MANUAL' && fixedFeeRub !== '' ? Number(fixedFeeRub) : undefined,
    minBillableMinutes: tariffInputMode === 'MANUAL' && minBillableMinutes !== '' ? Number(minBillableMinutes) : undefined,
    roundingMinutes: tariffInputMode === 'MANUAL' && roundingMinutes !== '' ? Number(roundingMinutes) : undefined,
    driverName: driverName.trim() || undefined, tariffFingerprint: confirmed ? tariffPreview?.fingerprint : undefined,
    tariffConfirmed: confirmed, expectedVersion: repeatIssue?.version,
  })
  const previewRepeatRun = async () => {
    if (!repeatIssue || !vehicleId) { setMessage('Выберите технику для целевого выезда.'); return }
    setBusy(`preview-${repeatIssue.id}`); setMessage('')
    try {
      const result = await post<ResidentRepeatRunPreview>(`/api/resident-issues/${repeatIssue.id}/repeat-run/preview`, repeatPayload(false))
      setTariffPreview(result); setTariffConfirmed(false)
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось рассчитать условия выезда') }
    finally { setBusy('') }
  }
  const repeatRun = async () => {
    if (!repeatIssue || !vehicleId || !tariffPreview || !tariffConfirmed) {
      setMessage('Сначала обновите финансовый preview и подтвердите показанные условия.'); return
    }
    setBusy(repeatIssue.id); setMessage('')
    try {
      const result = await post<ResidentIssue>(`/api/resident-issues/${repeatIssue.id}/repeat-run`, repeatPayload(true))
      setIssues(current => current.map(item => item.id === result.id ? result : item))
      setMessage(`Целевой выезд по обращению ${result.publicCode} создан.`); setRepeatIssue(null)
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось создать целевой выезд') }
    finally { setBusy('') }
  }

  if (!settlement) return <AppShell><Loading label="Загружаем обращения жителей" /></AppShell>
  return <AppShell settlementName={settlement.name} settlementId={settlement.id}>
    <div className="page-head"><div><p className="eyebrow">Жители</p><h1>Обращения по зимней уборке</h1><p>Исходный текст остаётся внутренним. Перед публикацией управляющий готовит обезличенную версию и отдельно разрешает фотографию.</p></div>
      <a className="button button-secondary" href={`/p/${settlement.publicSlug}`} target="_blank" rel="noreferrer">Открыть публичную страницу ↗</a></div>
    {message && <div className={message.includes('создан') || message.includes('проверена') || message.includes('Обращение') ? 'alert alert-success' : 'alert alert-error'}>{message}</div>}

    {decisionIssue && <section className="panel resident-decision-form"><div><p className="eyebrow">Обращение {decisionIssue.publicCode}</p><h2>{decisionStatus === 'CONFIRMED' ? 'Модерация перед публикацией' : decisionStatus === 'RESOLVED' ? 'Что было сделано?' : 'Почему проблема не подтвердилась?'}</h2><p><b>Внутренний текст:</b> {decisionIssue.description}</p></div>
      {decisionStatus === 'CONFIRMED' ? <><label>Публичный обезличенный текст<textarea value={publicDescription} onChange={event => setPublicDescription(event.target.value)} minLength={3} maxLength={1200} required /></label>
        {decisionIssue.photoUrl && settlement.residentIssuePhotoEnabled && <label className="check-field"><input type="checkbox" checked={publishPhoto} onChange={event => setPublishPhoto(event.target.checked)} /><span>Показывать эту фотографию жителям</span></label>}</>
        : <><label>Внутренний комментарий<textarea value={decisionComment} onChange={event => setDecisionComment(event.target.value)} minLength={3} maxLength={1200} required /></label><label>Публичный обезличенный ответ жителю<textarea value={publicDecisionComment} onChange={event => setPublicDecisionComment(event.target.value)} minLength={3} maxLength={1200} required /></label></>}
      <div className="form-actions"><button className="button button-primary" disabled={busy === decisionIssue.id} onClick={() => void update(decisionIssue, decisionStatus)}>Сохранить</button><button className="button button-ghost" onClick={() => setDecisionIssue(null)}>Отмена</button></div></section>}

    {publicationIssue && <section className="panel resident-decision-form"><div><p className="eyebrow">Публичная версия {publicationIssue.publicCode}</p><h2>Повторная проверка без переоткрытия обращения</h2><p>Внутренний текст и статус не меняются. Здесь можно безопасно обезличить уже закрытое обращение и заново решить, показывать ли фотографию.</p></div>
      {publicationIssue.status !== 'REJECTED' && <label>Публичный обезличенный текст<textarea value={publicationDescription} onChange={event => setPublicationDescription(event.target.value)} minLength={3} maxLength={1200} /></label>}
      {['RESOLVED', 'REJECTED'].includes(publicationIssue.status) && <label>Публичный ответ<textarea value={publicationResolution} onChange={event => setPublicationResolution(event.target.value)} minLength={3} maxLength={1200} /></label>}
      {publicationIssue.photoUrl && settlement.residentIssuePhotoEnabled && publicationIssue.status !== 'REJECTED' && <label className="check-field"><input type="checkbox" checked={publicationPhoto} onChange={event => setPublicationPhoto(event.target.checked)} /><span>Показывать фотографию жителям</span></label>}
      <div className="form-actions"><button className="button button-primary" disabled={busy === publicationIssue.id} onClick={() => void savePublicationReview()}>Сохранить публичную версию</button><button className="button button-ghost" onClick={() => setPublicationIssue(null)}>Отмена</button></div></section>}

    {repeatIssue && <section className="panel resident-decision-form"><div><p className="eyebrow">Целевой выезд по {repeatIssue.publicCode}</p><h2>Назначить ресурсы и подтвердить тариф</h2><p>{repeatIssue.linkedWorkSessionId ? 'Ресурсы предложены из последнего релевантного выезда по этой дороге. Финансовые условия применяются только после отдельного preview.' : 'Подходящего предыдущего выезда нет — выберите ресурсы явно.'}</p></div>
      <div className="settings-grid">
        <label>Техника<select value={vehicleId} onChange={event => { const value = event.target.value; setVehicleId(value); const vehicle = vehicles.find(item => item.id === value); setContractorId(vehicle?.contractorId || ''); invalidateTariff() }} required><option value="">Выберите технику</option>{vehicles.map(item => <option key={item.id} value={item.id}>{item.name}{item.plateNumber ? ` · ${item.plateNumber}` : ''}</option>)}</select></label>
        <label>Подрядчик<select value={contractorId} onChange={event => { setContractorId(event.target.value); invalidateTariff() }}><option value="">Внутренняя техника / без подрядчика</option>{contractors.map(item => <option key={item.id} value={item.id} disabled={!!vehicleId && vehicles.find(vehicle => vehicle.id === vehicleId)?.contractorId !== item.id}>{item.name}</option>)}</select><small>Подрядчик должен совпадать с назначением техники.</small></label>
        <label>Погодное основание<select value={weatherEventId} onChange={event => setWeatherEventId(event.target.value)}><option value="">Создать основание из обращения</option>{weather.map(item => <option key={item.id} value={item.id}>{item.type} · {formatDate(item.startedAt, settlement.timezone)}</option>)}</select></label>
        <label>Режим<select value={sessionMode} onChange={event => { setSessionMode(event.target.value as 'REAL' | 'TEST'); invalidateTariff() }}><option value="REAL">Официальный выезд</option><option value="TEST">Пробный выезд</option></select></label>
        <label>Источник условий<select value={tariffInputMode} onChange={event => { setTariffInputMode(event.target.value as 'AUTO' | 'MANUAL'); invalidateTariff() }}><option value="AUTO">Автоматически: действующий тариф или релевантный выезд</option><option value="MANUAL">Указать вручную</option></select></label>
        <label>Водитель<input value={driverName} onChange={event => setDriverName(event.target.value)} placeholder="Можно оставить пустым" /></label>
        {tariffInputMode === 'MANUAL' && <><label>Режим оплаты<select value={billingMode} onChange={event => { setBillingMode(event.target.value as BillingMode); invalidateTariff() }}><option value="HOURLY">Почасовой</option><option value="FIXED">Фиксированный</option><option value="HOURLY_WITH_FIXED_FEE">Почасовой + фикс</option></select></label>
          {billingMode !== 'FIXED' && <label>Ставка, ₽/ч<input type="number" min={sessionMode === 'TEST' ? 0 : 1} value={hourlyRateRub} onChange={event => { setHourlyRateRub(event.target.value); invalidateTariff() }} /></label>}
          {billingMode !== 'HOURLY' && <label>Фиксированная часть, ₽<input type="number" min="1" value={fixedFeeRub} onChange={event => { setFixedFeeRub(event.target.value); invalidateTariff() }} /></label>}
          <label>Минимум, минут<input type="number" min="0" max="10080" value={minBillableMinutes} onChange={event => { setMinBillableMinutes(event.target.value); invalidateTariff() }} /></label>
          <label>Округление, минут<input type="number" min="0" max="1440" value={roundingMinutes} onChange={event => { setRoundingMinutes(event.target.value); invalidateTariff() }} /></label></>}
      </div>
      <div className="form-actions"><button className="button button-secondary" disabled={busy === `preview-${repeatIssue.id}` || !vehicleId} onClick={() => void previewRepeatRun()}>Обновить финансовый preview</button></div>
      {tariffPreview && <div className="resident-tariff-preview"><h3>Условия, которые попадут в выезд</h3><dl>
        <div><dt>Источник</dt><dd>{tariffPreview.tariffSourceLabel}</dd></div><div><dt>Режим выезда</dt><dd>{tariffPreview.sessionMode === 'REAL' ? 'Официальный' : 'Пробный'}</dd></div>
        <div><dt>Оплата</dt><dd>{tariffPreview.billable ? 'Оплачиваемый' : 'Неоплачиваемый'}</dd></div><div><dt>Тариф</dt><dd>{billingLabels[tariffPreview.billingMode]}</dd></div>
        <div><dt>Ставка</dt><dd>{formatMoney(tariffPreview.hourlyRateRub)} / час</dd></div><div><dt>Фиксированная часть</dt><dd>{formatMoney(tariffPreview.fixedFeeRub)}</dd></div>
        <div><dt>Минимум</dt><dd>{tariffPreview.minBillableMinutes} мин</dd></div><div><dt>Округление</dt><dd>{tariffPreview.roundingMinutes ? `${tariffPreview.roundingMinutes} мин вверх` : 'без округления'}</dd></div>
        <div><dt>Ночной коэффициент</dt><dd>{(tariffPreview.nightRateMultiplierBps / 10000).toFixed(2)}×{tariffPreview.nightWindow ? ` · ${tariffPreview.nightWindow}` : ''}</dd></div>
      </dl>{tariffPreview.warning && <div className="alert alert-warning">{tariffPreview.warning}</div>}
        <label className="check-field"><input type="checkbox" checked={tariffConfirmed} onChange={event => setTariffConfirmed(event.target.checked)} /><span>Подтверждаю именно эти условия оплаты и режим выезда</span></label></div>}
      <div className="form-actions"><button className="button button-primary" disabled={busy === repeatIssue.id || !tariffPreview || !tariffConfirmed} onClick={() => void repeatRun()}>Создать целевой выезд</button><button className="button button-ghost" onClick={() => setRepeatIssue(null)}>Отмена</button></div></section>}

    <div className="metrics-grid"><article className="metric-card"><small>Открыто</small><strong>{open.length}</strong><span>требуют решения</span></article><article className="metric-card"><small>Новые</small><strong>{issues.filter(item => item.status === 'NEW').length}</strong><span>ещё не модерированы</span></article><article className="metric-card"><small>Целевые выезды</small><strong>{issues.filter(item => item.repeatSessionId).length}</strong><span>созданы из обращений</span></article><article className="metric-card"><small>Устранено</small><strong>{issues.filter(item => item.status === 'RESOLVED').length}</strong><span>с опубликованным решением</span></article></div>
    <section className="panel resident-admin-list"><div className="panel-head"><div><p className="eyebrow">Очередь решений</p><h2>Все обращения</h2></div><span>{issues.length}</span></div>
      {!issues.length && <div className="empty">Обращений пока нет.</div>}
      {issues.map(issue => <article key={issue.id} className={`resident-admin-item resident-admin-item-${issue.status.toLowerCase()}`}><div className="resident-admin-main"><div className="resident-admin-title"><strong>{issue.roadSegmentName}</strong><span>№ {issue.publicCode}</span></div>
        <p><b>Внутренний текст:</b> {issue.description}</p>{issue.publicDescription && <p><b>Публично:</b> {issue.publicDescription}</p>}
        <small>{typeLabels[issue.type]} · {formatDate(issue.createdAt, settlement.timezone)} · подтвердили {issue.supportCount}</small>
        {issue.publicationReviewRequired && <div className="alert alert-warning">Публичная версия отозвана после безопасного обновления и требует повторной проверки.</div>}
        {issue.photoUrl && <a href={issue.photoUrl} target="_blank" rel="noreferrer">Открыть исходную фотографию ↗</a>}{issue.publicPhotoVisible && <small>Фотография разрешена для публичного показа.</small>}
        {issue.resolutionComment && <div className="resident-resolution"><b>Внутреннее решение:</b> {issue.resolutionComment}</div>}{issue.publicResolutionComment && <div className="resident-resolution"><b>Публичный ответ:</b> {issue.publicResolutionComment}</div>}</div>
        <div className="resident-admin-status"><span>{statusLabels[issue.status]}</span><div className="resident-admin-actions">
          {issue.status === 'NEW' && <button className="button button-secondary" disabled={busy === issue.id} onClick={() => openModeration(issue)}>Проверить и опубликовать</button>}
          {issue.status === 'CONFIRMED' && !issue.repeatSessionId && <button className="button button-primary" disabled={busy === issue.id} onClick={() => openRepeat(issue)}>Назначить целевой выезд</button>}
          {issue.repeatSessionId && <Link className="button button-secondary" to={`/admin/work-sessions/${issue.repeatSessionId}`}>Открыть выезд</Link>}
          {issue.status !== 'NEW' && <button className={issue.publicationReviewRequired ? 'button button-primary' : 'button button-secondary'} onClick={() => openPublicationReview(issue)}>{issue.publicationReviewRequired ? 'Повторно проверить публикацию' : 'Изменить публичную версию'}</button>}
          {issue.status !== 'NEW' && !['RESOLVED', 'REJECTED'].includes(issue.status) && <button className="button button-ghost" disabled={busy === issue.id} onClick={() => openDecision(issue, 'RESOLVED')}>Отметить устранённым</button>}
          {!['RESOLVED', 'REJECTED'].includes(issue.status) && <button className="button button-ghost" disabled={busy === issue.id} onClick={() => openDecision(issue, 'REJECTED')}>Не подтвердилось</button>}
        </div></div></article>)}
    </section>
  </AppShell>
}
