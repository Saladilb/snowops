import { useEffect, useMemo, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { api, patch, post } from '../api'
import { AppShell } from '../components/AppShell'
import { DecisionDialog } from '../components/DecisionDialog'
import { Loading } from '../components/Loading'
import { MapView } from '../components/MapView'
import { MetricCard } from '../components/MetricCard'
import { StatusPill } from '../components/StatusPill'
import { CoverageOverrideControl } from '../components/session/CoverageOverrideControl'
import { ReportLifecyclePanel } from '../components/session/ReportLifecyclePanel'
import { SessionReviewForm } from '../components/session/SessionReviewForm'
import { DriverInputStatusPanel } from '../components/session/DriverInputStatusPanel'
import { formatDate, formatDuration, formatMoney, formatPercent, statusLabel } from '../format'
import type { Coverage, CoverageStatus, EvidenceMedia, EvidenceStatus, PublicRoadStatus, Report, RoadSegment, Settlement, WorkSession } from '../types'

const publicStatus = (status?: string): PublicRoadStatus => {
  if (status === 'COVERED') return 'LIKELY_CLEANED'
  if (status === 'PARTIALLY_COVERED' || status === 'DISPUTED') return 'DISPUTED'
  if (status === 'UNREACHABLE') return 'BLOCKED'
  if (status === 'IGNORED') return 'NOT_IN_SCOPE'
  return 'NOT_CLEANED'
}

export function SessionDetailPage() {
  const { id } = useParams()
  const [session, setSession] = useState<WorkSession | null>(null)
  const [settlement, setSettlement] = useState<Settlement | null>(null)
  const [roads, setRoads] = useState<RoadSegment[]>([])
  const [reportHistory, setReportHistory] = useState<Report[]>([])
  const [loading, setLoading] = useState(true)
  const [busy, setBusy] = useState('')
  const [message, setMessage] = useState('')
  const [showReview, setShowReview] = useState(false)
  const [manualStartOpen, setManualStartOpen] = useState(false)
  const [manualStartReason, setManualStartReason] = useState('Водитель не может открыть ссылку; ручной запуск зафиксирован ответственным.')
  const [cancelOpen, setCancelOpen] = useState(false)

  const load = async () => {
    if (!id) return
    const current = await api<WorkSession>(`/api/work-sessions/${id}`)
    const [settlementData, roadData, reports] = await Promise.all([
      api<Settlement>(`/api/settlements/${current.settlementId}`),
      api<RoadSegment[]>(`/api/settlements/${current.settlementId}/road-segments`),
      api<Report[]>(`/api/work-sessions/${current.id}/reports`),
    ])
    setSession(current); setSettlement(settlementData); setReportHistory(reports)
    const coverage = new Map(current.coverage.map(item => [item.roadSegmentId, item]))
    setRoads(roadData.map(road => ({ ...road,
      publicStatus: publicStatus(coverage.get(road.id)?.finalStatus || coverage.get(road.id)?.status),
      coveragePercent: coverage.get(road.id)?.coveragePercent,
      evidenceScore: coverage.get(road.id)?.evidenceScore,
    })))
    setLoading(false)
  }
  useEffect(() => { load() }, [id])
  useEffect(() => {
    if (session?.status !== 'ACTIVE') return
    const timer = window.setInterval(() => { void load() }, 5000)
    return () => window.clearInterval(timer)
  }, [id, session?.status])

  const act = async (action: string, body?: unknown): Promise<boolean> => {
    if (!id) return false
    setBusy(action); setMessage('')
    try {
      await post(`/api/work-sessions/${id}/${action}`, body)
      setMessage('Данные выезда обновлены.')
      await load()
      return true
    } catch (caught) {
      setMessage(caught instanceof Error ? caught.message : 'Операция не выполнена')
      return false
    } finally { setBusy('') }
  }

  const manualStart = async () => {
    if (!manualStartReason.trim()) return
    if (await act('start', { forceReason: manualStartReason.trim() })) setManualStartOpen(false)
  }

  const priorityCoverage = useMemo(() => {
    if (!session) return 0
    const values = session.coverage.filter(item => item.priority === 'CRITICAL' || item.priority === 'MAIN')
    return values.length ? values.reduce((sum, item) => sum + item.coveragePercent, 0) / values.length : 0
  }, [session])

  const moderate = async (item: EvidenceMedia, status: EvidenceStatus, publicVisible: boolean) => {
    setBusy(`evidence-${item.id}`); setMessage('')
    try {
      await patch(`/api/evidence/${item.id}`, {
        status, publicVisible,
        moderationNote: status === 'APPROVED' ? 'Кадр проверен ответственным.' : status === 'REJECTED' ? 'Кадр скрыт ответственным.' : null,
      })
      setMessage('Медиадоказательство обновлено.'); await load()
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось обновить кадр') }
    finally { setBusy('') }
  }

  const overrideCoverage = async (item: Coverage, status: CoverageStatus, notes: string) => {
    setBusy(`coverage-${item.roadSegmentId}`); setMessage('')
    try {
      await patch(`/api/work-sessions/${session?.id}/coverage/${item.roadSegmentId}`, { status, notes, expectedVersion: item.version })
      setMessage('Данные выезда обновлены.'); await load()
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось скорректировать участок') }
    finally { setBusy('') }
  }

  if (loading || !session || !settlement) return <AppShell><Loading label="Собираем доказательную историю" /></AppShell>

  const driverUrl = session.driverPath ? `${window.location.origin}${session.driverPath}` : ''
  const latestGpsAt = session.track.at(-1)?.recordedAt
  const gpsGapSeconds = session.status === 'ACTIVE' && session.startedAt
    ? Math.floor((Date.now() - new Date(latestGpsAt || session.startedAt).getTime()) / 1000) : 0
  const approvalAllowsPublication = session.cost?.approvalStatus === 'APPROVED' || session.cost?.approvalStatus === 'ADJUSTED'
  const coverageEditable = session.status === 'COMPLETED'
  return <AppShell settlementName={settlement.name} settlementId={settlement.id}>
    <div className="page-head session-head"><div><div className="head-kicker"><Link to={`/admin/settlements/${settlement.id}`}>← {settlement.name}</Link><StatusPill status={session.status} pulse={session.status === 'ACTIVE'} /></div>
      <h1>{session.reason}</h1>{session.sessionMode === 'TEST' && <p className="eyebrow">Тестовый выезд — не входит в рабочую статистику</p>}<p>{session.vehicleName || 'Техника не назначена'} · {session.contractorName || 'Подрядчик не назначен'}</p></div>
      <div className="head-actions">
        {session.driverPath ? <button className="button button-ghost" onClick={() => navigator.clipboard.writeText(driverUrl)}>Копировать ссылку</button> : <span className="muted">Водительская ссылка отозвана</span>}
        {session.driverPath && <a className="button button-secondary" href={session.driverPath} target="_blank" rel="noreferrer">Водительская страница ↗</a>}
      </div></div>
    {message && <div className={message.includes('обнов') ? 'alert alert-success' : 'alert alert-error'}>{message}</div>}
    {gpsGapSeconds > 30 && <div className="alert alert-error">GPS не поступал {Math.floor(gpsGapSeconds / 60) ? `${Math.floor(gpsGapSeconds / 60)} мин` : `${gpsGapSeconds} сек`}. Водителю нужно проверить геолокацию и связь; точки из офлайн-буфера догрузятся автоматически.</div>}

    <DriverInputStatusPanel session={session} />

    {session.qualityWarnings?.length > 0 && <section className="quality-warnings">{session.qualityWarnings.map(item => <div className={`quality-warning quality-${item.severity.toLowerCase()}`} key={item.code}>
      <b>{item.severity === 'HIGH' ? 'Критично' : item.severity === 'MEDIUM' ? 'Проверить' : 'Инфо'}</b><span>{item.message}</span>
    </div>)}</section>}

    <div className="action-bar">
      <div><small>Следующий шаг</small><strong>{session.status === 'PLANNED' ? 'Передайте ссылку водителю' : session.status === 'ACTIVE' ? 'Дождитесь завершения маршрута' : session.status === 'PAUSED' ? 'Пауза не попадает в деньги и покрытие' : session.status === 'COMPLETED' ? (!session.driverSyncConfirmedAt && !session.driverInputClosedAt ? 'Дождитесь синхронизации телефона или осознанно закройте окно' : 'Проверьте расчёт') : session.status === 'REVIEWED' ? approvalAllowsPublication ? 'Опубликуйте отчёт' : 'Утвердите или скорректируйте сумму' : 'История сохранена'}</strong></div>
      <div>
        {session.status === 'PLANNED' && <button className="button button-primary" onClick={() => setManualStartOpen(true)} disabled={!!busy}>Запустить вручную</button>}
        {session.status === 'ACTIVE' && <button className="button button-secondary" onClick={() => act('pause')} disabled={!!busy}>Пауза — не считать время</button>}
        {session.status === 'PAUSED' && <button className="button button-secondary" onClick={() => act('start')} disabled={!!busy}>Возобновить</button>}
        {(session.status === 'ACTIVE' || session.status === 'PAUSED') && <button className="button button-primary" onClick={() => act('complete')} disabled={!!busy}>Завершить выезд</button>}
        {(session.status === 'PLANNED' || session.status === 'ACTIVE' || session.status === 'PAUSED') && <button className="button button-ghost" onClick={() => act('driver-link/rotate')} disabled={!!busy}>Перевыпустить ссылку</button>}
        {session.driverPath && (session.status === 'PLANNED' || session.status === 'ACTIVE' || session.status === 'PAUSED') && <button className="button button-ghost" onClick={() => act('driver-link/revoke')} disabled={!!busy}>Отозвать ссылку</button>}
        {(session.status === 'PLANNED' || session.status === 'ACTIVE' || session.status === 'PAUSED') && <button className="button button-ghost danger-button" onClick={() => setCancelOpen(true)} disabled={!!busy}>Отменить</button>}
        {session.status === 'COMPLETED' && <button className="button button-primary" onClick={() => setShowReview(value => !value)} disabled={!!busy}>Проверить расчёт</button>}
        {session.status === 'REVIEWED' && <button className="button button-ghost" onClick={() => setShowReview(value => !value)} disabled={!!busy}>Изменить проверку</button>}
        {session.status === 'REVIEWED' && approvalAllowsPublication && <button className="button button-primary" onClick={() => act('publish')} disabled={!!busy}>Опубликовать жителям</button>}
        {session.operationId && (session.status === 'COMPLETED' || session.status === 'REVIEWED') && <Link className="button button-secondary" to={`/admin/settlements/${settlement.id}/work-sessions?operationId=${session.operationId}&correctiveParentSessionId=${session.id}`}>+ Корректирующий выезд</Link>}
        {session.cost && <a className="button button-ghost" href={`/api/work-sessions/${session.id}/report/print`} target="_blank" rel="noreferrer">Печать / PDF</a>}
      </div>
    </div>

    {showReview && session.cost && <SessionReviewForm session={session} disabled={!!busy} onSubmit={async body => { if (await act('review', body)) setShowReview(false) }} />}

    <DecisionDialog open={manualStartOpen} title="Ручной запуск выезда" description="Причина сохранится в журнале решений. Используйте ручной запуск только когда водитель не может подтвердить старт самостоятельно." confirmLabel="Запустить выезд" busy={busy === 'start'} confirmDisabled={!manualStartReason.trim()} onCancel={() => setManualStartOpen(false)} onConfirm={manualStart}>
      <label>Причина ручного запуска<textarea rows={4} maxLength={2000} value={manualStartReason} onChange={event => setManualStartReason(event.target.value)} /></label>
    </DecisionDialog>
    <DecisionDialog open={cancelOpen} title="Отменить выезд?" description="Уже записанные GPS-точки и кадры сохранятся в журнале. Отменённый выезд нельзя продолжить." confirmLabel="Отменить выезд" danger busy={busy === 'cancel'} onCancel={() => setCancelOpen(false)} onConfirm={async () => { if (await act('cancel')) setCancelOpen(false) }} />

    <div className="metric-grid">
      <MetricCard label="Время смены" value={formatDuration(session.cost?.totalMinutes)} hint={`${formatDuration(session.cost?.activeMovementMinutes)} в движении`} />
      <MetricCard label="Приоритетные дороги" value={formatPercent(priorityCoverage)} hint={`${session.coverage.filter(item => item.status === 'DISPUTED' || item.status === 'PARTIALLY_COVERED').length} спорных участка`} tone="accent" />
      <MetricCard label="Расчётная стоимость" value={formatMoney(session.cost?.calculatedAmountRub)} hint={session.billingMode === 'FIXED' ? `фикс ${formatMoney(session.fixedFeeRub)}` : `${formatMoney(session.hourlyRateRub)} / час`} />
      <MetricCard label="Утверждено" value={formatMoney(session.cost?.approvedAmountRub)} hint={session.cost?.approvalStatus || 'ожидает проверки'} />
    </div>

    <div className="content-grid two-one session-layout">
      <section className="panel map-panel"><div className="panel-head"><div><p className="eyebrow">GPS-факт</p><h2>Маршрут и покрытие</h2></div><span>{session.track.length} точек</span></div>
        <MapView roads={roads} track={session.track} evidence={session.evidence} center={[settlement.mapCenterLat, settlement.mapCenterLon]} mode="public" height={520} />
      </section>
      <aside className="panel fact-panel"><p className="eyebrow">Карточка решения</p><h2>Почему выехали</h2>
        <dl><dt>Погодное событие</dt><dd>{statusLabel[session.weatherEventType || ''] || session.weatherEventType || 'Ручное решение'}</dd>
          <dt>Зимний план</dt><dd>{session.cleaningPlanName || 'Все активные дороги'}</dd><dt>Начало</dt><dd>{formatDate(session.startedAt, settlement.timezone)}</dd>
          <dt>Завершение</dt><dd>{formatDate(session.endedAt, settlement.timezone)}</dd><dt>Минимальный выезд</dt><dd>{session.minBillableMinutes} мин</dd><dt>Правило оплаты</dt><dd>{session.billingMode === 'FIXED' ? `фикс ${formatMoney(session.fixedFeeRub)}` : session.billingMode === 'HOURLY_WITH_FIXED_FEE' ? `${formatMoney(session.fixedFeeRub)} + ${formatMoney(session.hourlyRateRub)}/ч` : `${formatMoney(session.hourlyRateRub)}/ч`}</dd><dt>Округление</dt><dd>{session.roundingMinutes ? `до ${session.roundingMinutes} мин вверх` : 'без округления'}</dd><dt>Ссылка действует до</dt><dd>{formatDate(session.driverTokenExpiresAt, settlement.timezone)}</dd>
          <dt>Комментарий водителя</dt><dd>{session.driverComment || 'Нет комментария'}</dd></dl>
        <div className="note-box"><b>О доказательности</b><p>GPS подтверждает вероятный проход техники по сегменту, но не оценивает качество снежного отвала.</p></div>
      </aside>
    </div>

    {(session.mediaCaptureEnabled || session.evidence.length > 0) && <section className="panel evidence-section"><div className="panel-head"><div><p className="eyebrow">Фото и видео</p><h2>{session.status === 'ACTIVE' ? 'Оперативная фиксация' : 'Медиадоказательства'}</h2></div>
      <span>{session.evidence.length} файлов{session.status === 'ACTIVE' ? ' · обновление 5 сек' : ''}</span></div>
      <div className="evidence-grid">{session.evidence.map(item => <article className="evidence-card" key={item.id}>
        <div className="evidence-preview">{!item.contentUrl
          ? <div className="evidence-expired">Файл удалён по сроку хранения</div>
          : item.mediaType === 'PHOTO'
            ? <img src={item.contentUrl} alt={`Автокадр ${formatDate(item.capturedAt, settlement.timezone)}`} loading="lazy" />
            : <video src={item.contentUrl} controls muted preload="metadata" />}
          <StatusPill status={item.status} /></div>
        <div className="evidence-card-copy"><b>{item.mediaType === 'PHOTO' ? 'Автокадр' : `Видеоклип · ${item.durationSeconds || 0} сек`}</b>
          <small>{formatDate(item.capturedAt, settlement.timezone)} · {item.roadSegmentName || 'дорога не определена'} · {Math.max(1, Math.round(item.sizeBytes / 1024))} КБ</small>
          {item.moderationNote && <p>{item.moderationNote}</p>}
          <div className="evidence-actions">
            {item.status === 'PENDING' && <><button className="button button-primary" disabled={!!busy} onClick={() => moderate(item, 'APPROVED', true)}>Одобрить жителям</button><button className="button button-ghost" disabled={!!busy} onClick={() => moderate(item, 'REJECTED', false)}>Скрыть</button></>}
            {item.status === 'APPROVED' && <button className="button button-ghost" disabled={!!busy} onClick={() => moderate(item, 'APPROVED', !item.publicVisible)}>{item.publicVisible ? 'Убрать из публичного отчёта' : 'Показать жителям'}</button>}
            {item.status === 'REJECTED' && <button className="button button-ghost" disabled={!!busy} onClick={() => moderate(item, 'PENDING', false)}>Вернуть на проверку</button>}
          </div>
        </div>
      </article>)}</div>
      {!session.evidence.length && <div className="empty">Кадры появятся автоматически после запуска камеры на водительской странице.</div>}
      <p className="retention-note">Файлы автоматически удаляются по настроенному сроку хранения. Публикуются только одобренные ответственным кадры; звук не записывается.</p>
    </section>}

    <section className="panel coverage-table"><div className="panel-head"><div><p className="eyebrow">Проверка участков</p><h2>Покрытие дорог</h2></div>
      {session.status === 'COMPLETED' && <button className="button button-ghost" onClick={() => act('recalculate')}>Пересчитать</button>}</div>
      <div className="table-wrap"><table><thead><tr><th>Улица</th><th>Приоритет</th><th>Статус</th><th>Покрытие</th><th>GPS</th><th>Доверие</th><th>Диагностика</th><th>Корректировка</th></tr></thead>
        <tbody>{session.coverage.map(item => <tr key={item.roadSegmentId}><td><b>{item.roadName}</b>{item.manualOverride && <small>Ручное решение: {item.overrideReason || 'причина не указана'}{item.overrideBy ? ` · ${item.overrideBy}` : ''}</small>}{item.notes && !item.manualOverride && <small>{item.notes}</small>}</td><td>{statusLabel[item.priority]}</td><td><StatusPill status={item.finalStatus || item.status} />{item.manualOverride && <small>Авто: {statusLabel[item.automaticStatus]}</small>}</td><td>{formatPercent(item.automaticCoveragePercent)}<small>автоматическая оценка</small></td><td>{item.gpsPointsCount}<small>подписанных {item.trustedPointsCount} · браузерных {item.weakPointsCount}</small></td><td>{formatPercent(item.automaticEvidenceScore)}<small>{item.decisionSource === 'MANUAL' ? 'финал задан вручную' : 'автоматическое решение'}</small></td><td><small>{item.confidenceReason || 'Нет диагностических данных'}</small><small>{Math.round(item.matchedDistanceMeters)} м · {Math.round(item.matchedDurationSeconds / 60)} мин · проходов {item.passCount} · максимум {Math.round(item.longestContinuousPassMeters)} м · разрывов {item.gpsGapCount} · неоднозначных {item.ambiguousPointsCount}</small></td>
          <td>{coverageEditable ? <CoverageOverrideControl item={item} disabled={!!busy} onSave={(status, notes) => overrideCoverage(item, status, notes)} /> : <span className="muted">Зафиксировано</span>}</td></tr>)}</tbody></table></div>
      {!session.coverage.length && <div className="empty">Покрытие появится после первых GPS-точек.</div>}
    </section>

    {session.reports.length > 0 && (() => { const report = session.reports.find(item => item.type === 'PUBLIC'); return <section className="panel report-summary"><p className="eyebrow">Сформированный отчёт</p><h2>{report?.title}</h2>
      <p>{report?.summary}</p><small>{session.cost?.disclaimer}</small>{report?.snapshotSha256 && <div className="snapshot-proof"><b>Неизменяемый снимок v{report.snapshotVersion}</b><code>{report.snapshotSha256}</code><small>Опубликовал: {report.publishedBy || 'ответственный'}</small></div>}</section> })()}

    {reportHistory.length > 0 && <ReportLifecyclePanel history={reportHistory} canManage={session.canManageActions}
      disabled={!!busy} onCorrect={body => act('report/corrections', body)}
      onRevoke={reason => act('report/revoke', { reason })} timezone={settlement.timezone} />}

    {session.auditEvents?.length > 0 && <section className="panel"><div className="panel-head"><div><p className="eyebrow">История решений</p><h2>Audit log</h2></div><span>{session.auditEvents.length}</span></div>
      <div className="table-wrap"><table><thead><tr><th>Время</th><th>Событие</th><th>Кто</th><th>Детали</th></tr></thead><tbody>{session.auditEvents.map(event => <tr key={event.id}>
        <td>{formatDate(event.createdAt, settlement.timezone)}</td><td>{statusLabel[event.eventType] || event.eventType}</td><td>{event.actor} · {event.actorRole}</td><td>{event.details || '—'}</td>
      </tr>)}</tbody></table></div></section>}
  </AppShell>
}
