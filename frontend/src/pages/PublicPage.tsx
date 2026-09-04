import { useCallback, useEffect, useMemo, useState, type FormEvent } from 'react'
import { Link, useParams } from 'react-router-dom'
import { api, ApiError } from '../api'
import { Loading } from '../components/Loading'
import { MapView } from '../components/MapView'
import { MetricCard } from '../components/MetricCard'
import { PublicSeasonSection } from '../components/PublicSeasonSection'
import { StatusPill } from '../components/StatusPill'
import { formatDate, formatDuration, formatMoney, formatPercent, statusLabel } from '../format'
import { copyText } from '../publicShare'
import type { PublicSettlement, ResidentIssue, ResidentIssueType, RoadSegment } from '../types'

const attentionStatuses = new Set(['DISPUTED', 'BLOCKED', 'NOT_CLEANED', 'DELAYED'])
const issueTypeLabels: Record<ResidentIssueType, string> = {
  NOT_CLEANED: 'Улица не очищена', SNOW_BANK: 'Снежный вал', BLOCKED_ACCESS: 'Проезд заблокирован',
  SLIPPERY: 'Скользкий участок', PROPERTY_DAMAGE: 'Повреждение имущества', OTHER: 'Другая проблема',
}
const issueStatusLabels: Record<string, string> = {
  NEW: 'Получено', CONFIRMED: 'Подтверждено', PLANNED: 'Назначен повторный проезд',
  IN_PROGRESS: 'Исправляется', RESOLVED: 'Устранено', REJECTED: 'Не подтверждено', DUPLICATE: 'Объединено',
}

function publicRoadLabel(road: RoadSegment) {
  return statusLabel[road.publicStatus || ''] || 'Статус уточняется'
}

async function publicError(response: Response): Promise<string> {
  try {
    const body = await response.json() as { detail?: string; message?: string }
    return body.detail || body.message || `Ошибка ${response.status}`
  } catch {
    return `Ошибка ${response.status}`
  }
}

export function PublicPage() {
  const { slug = '', sessionId } = useParams()
  const [data, setData] = useState<PublicSettlement | null>(null)
  const [error, setError] = useState('')
  const [shareMessage, setShareMessage] = useState('')
  const [expanded, setExpanded] = useState<boolean | null>(null)
  const [issueType, setIssueType] = useState<ResidentIssueType>('NOT_CLEANED')
  const [issueRoadId, setIssueRoadId] = useState('')
  const [issueDescription, setIssueDescription] = useState('')
  const [issuePhoto, setIssuePhoto] = useState<File | null>(null)
  const [issueBusy, setIssueBusy] = useState(false)
  const [issueMessage, setIssueMessage] = useState('')
  const [issueCode, setIssueCode] = useState('')
  const [trackedIssue, setTrackedIssue] = useState<ResidentIssue | null>(null)
  const [trackBusy, setTrackBusy] = useState(false)
  const endpoint = sessionId ? `/public/${slug}/sessions/${sessionId}` : `/public/${slug}`

  const load = useCallback(() => {
    setError('')
    return api<PublicSettlement>(endpoint).then(value => {
      setData(value)
      setIssueRoadId(current => current || value.roads.find(road => road.winterActive && road.publicStatus !== 'NOT_IN_SCOPE')?.id || '')
    }).catch(caught => setError(caught instanceof Error ? caught.message : 'Страница недоступна'))
  }, [endpoint])

  useEffect(() => {
    void load()
    const timer = window.setInterval(() => {
      if (data?.currentSession?.status === 'ACTIVE' || data?.currentSession?.status === 'PAUSED') void load()
    }, 15000)
    return () => window.clearInterval(timer)
  }, [load, data?.currentSession?.status])

  const attentionRoads = useMemo(() => (data?.roads || [])
    .filter(road => attentionStatuses.has(road.publicStatus || ''))
    .sort((left, right) => (left.priority === 'CRITICAL' ? -1 : 0) - (right.priority === 'CRITICAL' ? -1 : 0))
    .slice(0, 10), [data?.roads])

  const issueRoads = useMemo(() => (data?.roads || []).filter(road => road.winterActive && road.publicStatus !== 'NOT_IN_SCOPE'), [data?.roads])

  const share = async () => {
    if (!data) return
    const url = window.location.href
    const text = `${data.share.text}\n${url}`
    try {
      if (navigator.share) {
        await navigator.share({ title: data.share.title, text: data.share.text, url })
        setShareMessage('Открыто меню отправки.')
      } else {
        await copyText(text)
        setShareMessage('Сообщение и ссылка скопированы.')
      }
    } catch (caught) {
      if (caught instanceof DOMException && caught.name === 'AbortError') return
      setShareMessage('Не удалось открыть отправку. Скопируйте ссылку отдельно.')
    }
  }

  const copyLink = async () => {
    try {
      await copyText(window.location.href)
      setShareMessage('Ссылка скопирована.')
    } catch (caught) {
      setShareMessage(caught instanceof Error ? caught.message : 'Не удалось скопировать ссылку.')
    }
  }

  const submitIssue = async (event: FormEvent) => {
    event.preventDefault()
    if (!issueRoadId) { setIssueMessage('Выберите улицу.'); return }
    setIssueBusy(true); setIssueMessage('')
    try {
      const body = new FormData()
      body.append('roadSegmentId', issueRoadId)
      body.append('type', issueType)
      body.append('description', issueDescription)
      if (issuePhoto && settlement.residentIssuePhotoEnabled) body.append('photo', issuePhoto)
      const response = await fetch(`/public/settlements/${encodeURIComponent(slug)}/issues`, { method: 'POST', body })
      if (!response.ok) throw new ApiError(response.status, await publicError(response))
      const result = await response.json() as ResidentIssue
      setIssueMessage(`Обращение ${result.publicCode} принято. Сохраните номер: до подтверждения управляющим текст обращения не публикуется.`)
      setIssueCode(result.publicCode); setTrackedIssue(result)
      setIssueDescription(''); setIssuePhoto(null)
      await load()
    } catch (caught) {
      setIssueMessage(caught instanceof Error ? caught.message : 'Не удалось отправить обращение.')
    } finally { setIssueBusy(false) }
  }

  const trackIssue = async () => {
    const code = issueCode.trim().toUpperCase()
    if (!code) { setIssueMessage('Введите номер обращения.'); return }
    setTrackBusy(true); setIssueMessage('')
    try {
      const result = await api<ResidentIssue>(`/public/settlements/${encodeURIComponent(slug)}/issues/${encodeURIComponent(code)}`)
      setTrackedIssue(result)
    } catch (caught) {
      setTrackedIssue(null); setIssueMessage(caught instanceof Error ? caught.message : 'Обращение не найдено.')
    } finally { setTrackBusy(false) }
  }

  if (error) return <main className="public-page"><div className="public-empty"><h1>Страница недоступна</h1><p>{error}</p></div></main>
  if (!data) return <Loading label="Открываем зимний статус" />

  const { settlement, currentSession, roadSummary } = data
  const isTest = currentSession?.sessionMode === 'TEST'
  const reportPublished = currentSession?.status === 'PUBLISHED'
  const active = currentSession?.status === 'ACTIVE' || currentSession?.status === 'PAUSED'
  const finalAmount = currentSession?.metrics.approvedAmountRub ?? currentSession?.metrics.calculatedAmountRub
  const detailsOpen = expanded ?? !settlement.publicCompactDefault
  const financeVisible = settlement.publicVisibilityProfile === 'STATUS_FINANCE' || settlement.publicVisibilityProfile === 'FULL'
  const evidenceVisible = settlement.publicVisibilityProfile === 'STATUS_EVIDENCE' || settlement.publicVisibilityProfile === 'FULL'
  const configured = roadSummary.totalInScope > 0

  return <main className="public-page">
    <header className="public-nav"><div className="login-brand"><span className="brand-mark">S</span><b>SnowOps</b></div>{sessionId ? <Link className="text-link" to={`/p/${slug}`}>← Текущий статус</Link> : <span>Публичный зимний статус</span>}</header>

    <section className={`public-hero public-hero-${active ? 'active' : reportPublished ? 'published' : 'neutral'}`}>
      <div className="public-hero-copy"><p className="eyebrow">{settlement.region || settlement.cityOrDistrict || 'Зимнее содержание'}</p><h1>{settlement.name}</h1><p>{settlement.addressText || 'Территория на публичной карте SnowOps'}</p>
        <div className="public-share-actions"><button className="button button-primary" onClick={() => void share()}>Поделиться статусом</button><button className="button button-light" onClick={() => void copyLink()}>Скопировать ссылку</button></div>
        {shareMessage && <small className="public-share-message">{shareMessage}</small>}
      </div>
      <div className="public-status-card"><div className="winter-status"><i className={active ? 'live' : ''} /><div><small>{sessionId ? 'Архивный отчёт' : 'Сейчас'}</small><strong>{data.winterStatus}</strong></div></div><h2>{roadSummary.headline}</h2><p>{roadSummary.detail}</p>{currentSession?.startedAt && <span>Выезд от {formatDate(currentSession.startedAt, settlement.timezone)}</span>}</div>
    </section>

    <section className="public-road-overview">
      <article className="public-road-stat public-road-stat-clean"><strong>{roadSummary.likelyCleaned}</strong><span>{reportPublished ? 'проверено' : 'зафиксирован проход'}</span><small>{reportPublished ? 'проверено и опубликовано ответственным' : 'предварительно по GPS техники'}</small></article>
      <article className="public-road-stat public-road-stat-live"><strong>{roadSummary.inProgress}</strong><span>в работе</span><small>техника находится на участке</small></article>
      <article className="public-road-stat public-road-stat-pending"><strong>{roadSummary.pending}</strong><span>ожидают</span><small>проход ещё не подтверждён</small></article>
      <article className="public-road-stat public-road-stat-attention"><strong>{roadSummary.attentionRequired}</strong><span>требуют внимания</span><small>спорные или заблокированные</small></article>
    </section>

    {!configured && <section className="public-setup-warning"><h2>Карта ещё не готова</h2><p>В зимнем плане нет активных дорог. До настройки территории показатели «0 из 0» не считаются успешным результатом.</p></section>}

    <section className="public-map-section"><div className="public-section-head"><div><p className="eyebrow">{isTest ? 'Карта пробного выезда' : 'Карта работ'}</p><h2>Что с каждой улицей</h2><p>Нажмите на участок карты, чтобы увидеть его текущий статус.</p></div><div className="map-legend"><span><i className="legend-clean" />{reportPublished ? 'Проверено' : 'Есть проход'}</span><span><i className="legend-progress" />В работе</span><span><i className="legend-disputed" />Требует внимания</span><span><i className="legend-pending" />Ожидает</span></div></div>
      <MapView roads={data.roads} evidence={evidenceVisible ? currentSession?.evidence || [] : []} center={[settlement.mapCenterLat, settlement.mapCenterLon]} zoom={settlement.mapZoom} mode="public" height={520} />
      <p className="data-notice">ⓘ {data.dataNotice}</p>
    </section>

    {attentionRoads.length > 0 && <section className="public-attention-roads"><div className="public-section-head"><div><p className="eyebrow">Нужно обратить внимание</p><h2>Участки без подтверждённого результата</h2></div><span>{attentionRoads.length}</span></div>
      <div className="public-road-list">{attentionRoads.map(road => <article key={road.id}><div><strong>{road.name}</strong><small>{statusLabel[road.priority] || road.priority}</small></div><span className={`public-road-state public-road-state-${(road.publicStatus || '').toLowerCase()}`}>{publicRoadLabel(road)}</span></article>)}</div>
      <p className="data-notice">Статус может означать непроходимый участок, недостаточно точный GPS или необходимость ручной проверки. Он сам по себе не доказывает нарушение подрядчика.</p>
    </section>}

    <section className="public-resident-issues">
      <div className="public-section-head"><div><p className="eyebrow">Связь с управляющим</p><h2>Обращения по зимней уборке</h2><p>{data.residentIssueIntakeMessage}</p></div><span>{data.residentIssueSummary.open} открыто</span></div>
      <div className="public-issue-layout">
        {data.residentIssueIntakeOpen ? <form className="public-issue-form" onSubmit={submitIssue}>
          <label>Улица<select value={issueRoadId} onChange={event => setIssueRoadId(event.target.value)} disabled={!configured} required>
            {!issueRoads.length && <option value="">Дороги ещё не настроены</option>}
            {issueRoads.map(road => <option key={road.id} value={road.id}>{road.name}</option>)}
          </select></label>
          <label>Проблема<select value={issueType} onChange={event => setIssueType(event.target.value as ResidentIssueType)}>
            {Object.entries(issueTypeLabels).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          </select></label>
          <label className="field-wide">Что произошло<textarea value={issueDescription} onChange={event => setIssueDescription(event.target.value)} minLength={5} maxLength={1200} required placeholder="Например: после прохода техники у въезда остался снежный вал" /></label>
          {settlement.residentIssuePhotoEnabled && <label className="field-wide">Фотография, необязательно<input type="file" accept="image/jpeg,image/png,image/webp" onChange={event => setIssuePhoto(event.target.files?.[0] || null)} /></label>}
          <small className="field-wide">Не указывайте телефон, номер дома и другие персональные данные. Исходный текст увидит только управляющий; публично появится отдельная обезличенная версия после модерации.</small>
          <button className="button button-primary" disabled={issueBusy || !configured}>{issueBusy ? 'Отправляем…' : 'Отправить обращение'}</button>
          {issueMessage && <p className={issueMessage.includes('принято') ? 'public-issue-success' : 'public-issue-error'}>{issueMessage}</p>}
          <div className="public-issue-track field-wide"><label>Проверить своё обращение<input value={issueCode} onChange={event => setIssueCode(event.target.value)} placeholder="Например, SN-A1B2C3D4E5F6" /></label><button type="button" className="button button-light" disabled={trackBusy} onClick={() => void trackIssue()}>{trackBusy ? 'Проверяем…' : 'Показать статус'}</button></div>
          {trackedIssue && <div className="public-issue-tracked field-wide"><strong>№ {trackedIssue.publicCode} · {issueStatusLabels[trackedIssue.status] || trackedIssue.status}</strong><span>{trackedIssue.roadSegmentName}</span><p>{trackedIssue.description}</p>{trackedIssue.publicResolutionComment && <p><b>Решение:</b> {trackedIssue.publicResolutionComment}</p>}{trackedIssue.repeatSessionId && <small>Создан целевой выезд.</small>}</div>}
        </form> : <div className="public-issue-form public-issue-disabled"><h3>Приём новых обращений сейчас закрыт</h3><p>{data.residentIssueIntakeMessage}</p><div className="public-issue-track field-wide"><label>Проверить ранее созданное обращение<input value={issueCode} onChange={event => setIssueCode(event.target.value)} placeholder="Например, SN-A1B2C3D4E5F6" /></label><button type="button" className="button button-light" disabled={trackBusy} onClick={() => void trackIssue()}>{trackBusy ? 'Проверяем…' : 'Показать статус'}</button></div>{issueMessage && <p className="public-issue-error">{issueMessage}</p>}{trackedIssue && <div className="public-issue-tracked field-wide"><strong>№ {trackedIssue.publicCode} · {issueStatusLabels[trackedIssue.status] || trackedIssue.status}</strong><span>{trackedIssue.roadSegmentName}</span><p>{trackedIssue.description}</p>{trackedIssue.publicResolutionComment && <p><b>Решение:</b> {trackedIssue.publicResolutionComment}</p>}</div>}</div>}
        <div className="public-issue-list">
          {!data.residentIssues.length && <div className="public-empty-inline">Открытых подтверждённых обращений по территории сейчас нет.</div>}
          {data.residentIssues.map(issue => <article key={issue.id}>
            <div><strong>{issue.roadSegmentName}</strong><small>№ {issue.publicCode} · {issueTypeLabels[issue.type]}</small></div>
            <p>{issue.description}</p>
            {issue.photoUrl && <img src={issue.photoUrl} alt={`Обращение ${issue.publicCode}`} loading="lazy" />}
            <footer><span className={`public-issue-status public-issue-status-${issue.status.toLowerCase()}`}>{issueStatusLabels[issue.status] || issue.status}</span><small>{issue.supportCount > 1 ? `Подтвердили ${issue.supportCount} жителей` : 'Одно сообщение'}</small></footer>
          </article>)}
        </div>
      </div>
    </section>

    <div className="public-details-toggle"><button className="button button-light" onClick={() => setExpanded(!detailsOpen)}>{detailsOpen ? 'Скрыть подробности' : 'Показать подробности выезда'}</button></div>

    {detailsOpen && <>
      {currentSession && <section className="public-reason"><div><StatusPill status={currentSession.status} pulse={active} /><h2>{currentSession.reason}</h2>{reportPublished ? <p>{currentSession.publicComment || 'Результат проверен и опубликован ответственным.'}</p> : <p>Подробный итог появится после проверки ответственным.</p>}</div>
        <div><small>{isTest ? 'Начало пробного выезда' : 'Начало работ'}</small><strong>{formatDate(currentSession.startedAt, settlement.timezone)}</strong></div></section>}

      {currentSession && reportPublished && <div className="metric-grid public-metrics">
        <MetricCard label="Приоритетные дороги" value={formatPercent(currentSession.metrics.priorityCoveragePercent)} hint="въезд и основные улицы" tone="accent" />
        <MetricCard label="Жилые улицы" value={formatPercent(currentSession.metrics.residentialCoveragePercent)} hint="проверенный опубликованный результат" />
        <MetricCard label="Спорные участки" value={currentSession.metrics.disputedSegments} hint="требуют проверки" tone={currentSession.metrics.disputedSegments ? 'warning' : 'default'} />
        {financeVisible && <MetricCard label={currentSession.metrics.approvedAmountRub != null ? 'Утверждённая стоимость' : 'Расчётная стоимость'} value={formatMoney(finalAmount)} hint={currentSession.metrics.costPerHomeRub ? `${formatMoney(currentSession.metrics.costPerHomeRub)} на дом` : 'по опубликованному выезду'} />}
      </div>}

      {evidenceVisible && !!currentSession?.evidence.length && <section className="public-evidence"><div className="public-section-head"><div><p className="eyebrow">Проверено ответственным</p><h2>{isTest ? 'Кадры пробного выезда' : 'Кадры выполнения работ'}</h2></div><span>{currentSession.evidence.length}</span></div>
        <div className="public-evidence-grid">{currentSession.evidence.map(item => <article key={item.id}>
          {item.mediaType === 'PHOTO' ? <img src={item.contentUrl} alt={isTest ? 'Проверенный кадр пробного выезда' : 'Проверенный кадр уборки'} loading="lazy" /> : <video src={item.contentUrl} controls muted preload="metadata" />}
          <div><b>{item.roadSegmentName || 'Участок маршрута'}</b><small>{formatDate(item.capturedAt, settlement.timezone)}</small></div>
        </article>)}</div>
        <p className="data-notice">{isTest ? 'Пробный выезд не включается в официальный сезонный учёт. ' : ''}Показаны только материалы, проверенные ответственным.</p>
      </section>}

      {financeVisible && currentSession?.cost && reportPublished && <section className="public-cost panel"><div><p className="eyebrow">Прозрачные расходы</p><h2>Как получилась сумма</h2></div>
        <dl><div><dt>Режим оплаты</dt><dd>{statusLabel[currentSession.cost.billingMode] || currentSession.cost.billingMode}</dd></div><div><dt>Ставка</dt><dd>{currentSession.cost.billingMode === 'FIXED' ? formatMoney(currentSession.cost.fixedFeeRub) : `${formatMoney(currentSession.cost.hourlyRateRub)} / час`}</dd></div><div><dt>Время смены без пауз</dt><dd>{formatDuration(currentSession.cost.totalMinutes)}</dd></div>
          <div><dt>Активное движение</dt><dd>{formatDuration(currentSession.cost.activeMovementMinutes)}</dd></div><div><dt>Расчётная сумма</dt><dd>{formatMoney(currentSession.cost.calculatedAmountRub)}</dd></div>
          <div className="cost-total"><dt>Утверждено ответственным</dt><dd>{formatMoney(currentSession.cost.approvedAmountRub)}</dd></div></dl>
        <p>{currentSession.cost.disclaimer}</p></section>}

      {financeVisible && data.seasonSummary && <PublicSeasonSection summary={data.seasonSummary} archive={data.seasonArchive} />}

      <section className="public-history"><div className="public-section-head"><div><p className="eyebrow">Журнал сезона</p><h2>Последние опубликованные выезды</h2></div></div>
        {data.history.length === 0 ? <div className="public-empty-inline">Опубликованных выездов пока нет.</div> : <div className="history-grid">{data.history.map(item => <Link to={`/p/${slug}/session/${item.id}`} key={item.id} className="history-card">
          <div><small>{formatDate(item.startedAt, settlement.timezone)}</small><StatusPill status={item.status} /></div><h3>{item.reason}</h3><p>{item.publicComment}</p>
          <footer>{financeVisible && <strong>{formatMoney(item.metrics.approvedAmountRub ?? item.metrics.calculatedAmountRub)}</strong>}<span>{formatPercent(item.metrics.priorityCoveragePercent)} приоритетных дорог</span></footer>
        </Link>)}</div>}
      </section>
    </>}
    <footer className="public-footer"><div className="login-brand"><span className="brand-mark">S</span><b>SnowOps</b></div><p>Данные для прозрачности, а не автоматический суд над подрядчиком.</p></footer>
  </main>
}
