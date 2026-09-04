import { useCallback, useEffect, useRef, useState } from 'react'
import { api, post } from '../api'
import { Loading } from '../components/Loading'
import { StatusPill } from '../components/StatusPill'
import { formatDate } from '../format'
import { driverQueueKey, rememberDriverSessionId, rememberLastLocalGpsAt, storedDriverSessionId, storedLastLocalGpsAt } from '../driverStorage'
import { enqueueGpsPoint, gpsQueueStats, GpsQueueCapacityError, type QueuedGpsPoint } from '../gpsQueue'
import { DriverConsentPanel } from '../components/DriverConsentPanel'
import { DriverDeviceReadiness } from '../components/DriverDeviceReadiness'
import { DriverGpsStatus } from '../components/DriverGpsStatus'
import { DriverMediaStatus } from '../components/DriverMediaStatus'
import { DriverPendingCommandPanel } from '../components/DriverPendingCommandPanel'
import { DriverSyncStatus } from '../components/DriverSyncStatus'
import { DriverRecoveryPanel } from '../components/DriverRecoveryPanel'
import { evidenceQueueStats } from '../mediaQueue'
import { pruneDriverCommands, readDriverCommand, readDriverRecoveryCommand, type DriverLifecycleCommand } from '../driverCommandQueue'
import { driverPreflight } from '../driverPreflight'
import { elapsedSessionMinutes } from '../driverSessionCore'
import { useDriverMediaCapture } from '../hooks/useDriverMediaCapture'
import { useOnlineStatus } from '../hooks/useOnlineStatus'
import { useWakeLock } from '../hooks/useWakeLock'
import { useDriverSyncReporter } from '../hooks/useDriverSyncReporter'
import { useDriverTerminalRecovery } from '../hooks/useDriverTerminalRecovery'
import { useDriverLifecycleQueue } from '../hooks/useDriverLifecycleQueue'
import { useDriverGpsFlush } from '../hooks/useDriverGpsFlush'
import type { DriverSession, WorkStatus } from '../types'


interface PositionSnapshot { lat: number; lon: number; accuracyM?: number }
interface DriverHeartbeat { status: WorkStatus; gpsHealth: 'UNKNOWN' | 'OK' | 'DELAYED' | 'LOST'; lastGpsAt?: string; endedAt?: string }
export function DriverPage() {
  const token = new URLSearchParams(window.location.hash.replace(/^#/, '')).get('token') || ''
  const testRouteEnabled = import.meta.env.VITE_ENABLE_TEST_ROUTE === 'true'
  const [queueKey, setQueueKey] = useState(() => driverQueueKey(token || storedDriverSessionId() || 'cookie'))
  const [session, setSession] = useState<DriverSession | null>(null)
  const [loading, setLoading] = useState(true)
  const [busy, setBusy] = useState('')
  const [message, setMessage] = useState('')
  const [trackingWarning, setTrackingWarning] = useState('')
  const [driverComment, setDriverComment] = useState('')
  const [consentName, setConsentName] = useState('')
  const [consentAccepted, setConsentAccepted] = useState(false)
  const [gpsState, setGpsState] = useState<'idle' | 'waiting' | 'ok' | 'error' | 'offline'>('idle')
  const [buffered, setBuffered] = useState(0)
  const [mediaBuffered, setMediaBuffered] = useState(0)
  const [mediaBufferedBytes, setMediaBufferedBytes] = useState(0)
  const [gpsBlocked, setGpsBlocked] = useState(0)
  const [mediaBlocked, setMediaBlocked] = useState(0)
  const [lastLocalGpsAt, setLastLocalGpsAt] = useState<string | undefined>()
  const [lastServerGpsAt, setLastServerGpsAt] = useState<string | undefined>()
  const [pendingCommand, setPendingCommand] = useState<DriverLifecycleCommand | null>(null)
  const [recoveryCommandPresent, setRecoveryCommandPresent] = useState(false)
  const [preflightIssues, setPreflightIssues] = useState<string[]>([])
  const [preflightWarnings, setPreflightWarnings] = useState<string[]>([])
  const [storageFreeBytes, setStorageFreeBytes] = useState<number | undefined>()
  const [storagePersistent, setStoragePersistent] = useState<boolean | undefined>()
  const [oldestLocalGpsAt, setOldestLocalGpsAt] = useState<string | undefined>()
  const online = useOnlineStatus()
  const watchId = useRef<number | null>(null)
  const trackingGeneration = useRef(0)
  const latestPosition = useRef<PositionSnapshot | null>(null)
  const gpsWriteChain = useRef<Promise<void>>(Promise.resolve())
  const lastGpsAt = useRef<number>(0)
  const staleNotified = useRef(false)
  const bootstrapPromise = useRef<Promise<DriverSession> | null>(null)

  const applySession = useCallback((result: DriverSession) => {
    rememberDriverSessionId(result.id)
    setQueueKey(driverQueueKey(result.id))
    setSession(result)
    if (result.lastGpsAt) setLastServerGpsAt(result.lastGpsAt)
    if (result.driverConsentName) setConsentName(current => current || result.driverConsentName || '')
    setLoading(false)
  }, [])

  // Refreshes only through the HttpOnly session cookie. The one-time URL token must never be reused.
  const load = useCallback(async () => {
    applySession(await api<DriverSession>('/api/driver/session'))
  }, [applySession])

  const updateQueueState = useCallback((gps: Awaited<ReturnType<typeof gpsQueueStats>>, media: Awaited<ReturnType<typeof evidenceQueueStats>>) => {
    setBuffered(gps.count)
    setLastLocalGpsAt(gps.newestRecordedAt || storedLastLocalGpsAt(queueKey))
    setOldestLocalGpsAt(gps.oldestRecordedAt)
    setMediaBuffered(media.count)
    setMediaBufferedBytes(media.totalBytes)
    setGpsBlocked(gps.blockedCount)
    setMediaBlocked(media.blockedCount)
  }, [queueKey])

  const refreshQueueStatus = useCallback(async () => {
    try {
      const [gps, media, recoveryCommand] = await Promise.all([
        gpsQueueStats(queueKey), evidenceQueueStats(queueKey), readDriverRecoveryCommand(queueKey),
      ])
      updateQueueState(gps, media)
      setRecoveryCommandPresent(!!recoveryCommand)
      return { gps, media, recoveryCommand }
    } catch {
      setMessage('Локальное хранилище устройства недоступно. Не начинайте выезд, пока ошибка не устранена.')
      return undefined
    }
  }, [queueKey, updateQueueState])

  const {
    cameraState,
    videoRef,
    ensureCamera,
    startMediaCapture,
    stopCamera,
    flushEvidence,
    storeEvidence,
  } = useDriverMediaCapture({
    queueKey,
    session,
    latestPosition,
    onSessionRefresh: load,
    onQueueRefresh: refreshQueueStatus,
    onMessage: setMessage,
  })

  const reportSyncState = useDriverSyncReporter({ queueKey, session, lastLocalGpsAt, applySession, updateQueueState })


  useEffect(() => {
    let active = true
    if (!bootstrapPromise.current) {
      if (token) window.history.replaceState({}, document.title, '/driver')
      bootstrapPromise.current = token
        ? post<{ session: DriverSession; expiresAt: string }>('/api/driver/exchange', { token }).then(value => value.session)
        : api<DriverSession>('/api/driver/session')
    }
    bootstrapPromise.current.then(result => { if (active) applySession(result) })
      .catch(caught => {
        if (!active) return
        setMessage(caught instanceof Error ? caught.message : 'Ссылка недействительна')
        setLoading(false)
      })
    return () => { active = false }
  }, [applySession, token])

  useEffect(() => {
    let active = true
    void (async () => {
      await pruneDriverCommands()
      const command = await readDriverCommand(queueKey)
      if (!active) return
      setPendingCommand(command)
      await refreshQueueStatus()
      const result = await driverPreflight()
      if (!active) return
      setPreflightIssues(result.issues)
      setPreflightWarnings(result.warnings)
      setStorageFreeBytes(result.storageFreeBytes)
      setStoragePersistent(result.storagePersistent)
    })().catch(() => {
      if (active) setMessage('Локальное хранилище устройства недоступно. Не начинайте выезд, пока ошибка не устранена.')
    })
    return () => { active = false }
  }, [queueKey, refreshQueueStatus])


  const flush = useDriverGpsFlush({
    queueKey,
    load,
    setGpsState,
    setMessage,
    setBuffered,
    setLastLocalGpsAt,
    setOldestLocalGpsAt,
  })

  const warnWakeLockUnavailable = useCallback(() => {
    setTrackingWarning('Экран может погаснуть и браузер может остановить GPS. Отключите энергосбережение и не закрывайте SnowOps.')
  }, [])
  const { acquireWakeLock, releaseWakeLock } = useWakeLock(warnWakeLockUnavailable)

  const stopTrackingLocally = useCallback(() => {
    trackingGeneration.current += 1
    if (watchId.current != null) navigator.geolocation.clearWatch(watchId.current)
    watchId.current = null
    stopCamera()
    releaseWakeLock()
  }, [stopCamera, releaseWakeLock])

  const { flushPendingCommand, queueLifecycleCommand } = useDriverLifecycleQueue({
    queueKey,
    driverComment,
    mediaBuffered,
    gpsWriteChain,
    stopTrackingLocally,
    flush,
    flushEvidence,
    applySession,
    refreshQueueStatus,
    reportSyncState,
    setPendingCommand,
    setGpsState,
    setMessage,
  })


  const startWatch = useCallback(() => {
    if (watchId.current != null || !navigator.geolocation) {
      if (!navigator.geolocation) setGpsState('error')
      return
    }
    setGpsState('waiting')
    const generation = trackingGeneration.current + 1
    trackingGeneration.current = generation
    watchId.current = navigator.geolocation.watchPosition(position => {
      if (generation !== trackingGeneration.current) return
      setGpsState('ok')
      lastGpsAt.current = Date.now()
      staleNotified.current = false
      setTrackingWarning('')
      latestPosition.current = { lat: position.coords.latitude, lon: position.coords.longitude, accuracyM: position.coords.accuracy }
      const point: QueuedGpsPoint = {
        queueKey, recordedAt: new Date(position.timestamp).toISOString(), lat: position.coords.latitude, lon: position.coords.longitude,
        accuracyM: position.coords.accuracy, speedMps: position.coords.speed ?? undefined,
        headingDeg: position.coords.heading ?? undefined, source: 'BROWSER',
      }
      gpsWriteChain.current = gpsWriteChain.current.then(async () => {
        const count = await enqueueGpsPoint(point)
        setBuffered(count)
        setOldestLocalGpsAt(current => current || point.recordedAt)
        rememberLastLocalGpsAt(queueKey, point.recordedAt)
        setLastLocalGpsAt(point.recordedAt)
      }).catch(caught => {
        setGpsState('error')
        setTrackingWarning(caught instanceof GpsQueueCapacityError ? caught.message : 'Не удалось сохранить GPS-точку в офлайн-буфере.')
      })
    }, error => {
      if (generation !== trackingGeneration.current) return
      setGpsState('error'); setMessage(`Геолокация недоступна: ${error.message}`)
    }, { enableHighAccuracy: true, maximumAge: 3000, timeout: 15000 })
  }, [queueKey, refreshQueueStatus])

  useEffect(() => {
    if (session?.status !== 'ACTIVE' || !session.driverConsentAcceptedAt || pendingCommand) {
      releaseWakeLock()
      if (!pendingCommand) setTrackingWarning('')
      return
    }
    if (!lastGpsAt.current) lastGpsAt.current = session.startedAt ? new Date(session.startedAt).getTime() : Date.now()
    void acquireWakeLock()
    const checkRemoteState = async () => {
      try {
        const state = await post<DriverHeartbeat>('/api/driver/session/heartbeat')
        if (state.lastGpsAt) {
          lastGpsAt.current = Math.max(lastGpsAt.current, new Date(state.lastGpsAt).getTime())
          setLastServerGpsAt(state.lastGpsAt)
        }
        if (state.status !== 'ACTIVE') {
          stopTrackingLocally()
          setSession(current => current ? { ...current, status: state.status, endedAt: state.endedAt || current.endedAt, gpsHealth: state.gpsHealth, lastGpsAt: state.lastGpsAt || current.lastGpsAt } : current)
          setMessage(state.status === 'PAUSED'
            ? 'Ответственный поставил выезд на паузу. GPS и камера остановлены на этом телефоне.'
            : 'Статус выезда изменён ответственным. GPS и камера немедленно остановлены.')
          await load().catch(() => undefined)
          return
        }
        if (state.gpsHealth === 'LOST') setTrackingWarning('Сервер не получает GPS больше двух минут. Разблокируйте экран, откройте SnowOps и проверьте геолокацию.')
      } catch { /* offline queue remains authoritative until connectivity returns */ }
    }
    void checkRemoteState()
    const heartbeat = window.setInterval(() => { void checkRemoteState() }, 10000)
    const watchdog = window.setInterval(() => {
      if (Date.now() - lastGpsAt.current <= 120000) return
      setGpsState(navigator.onLine ? 'error' : 'offline')
      setTrackingWarning('GPS не поступает больше двух минут. Не завершайте выезд, пока координаты не восстановятся.')
      if (!staleNotified.current) {
        staleNotified.current = true
        if ('vibrate' in navigator) navigator.vibrate([200, 100, 200])
        if ('Notification' in window && Notification.permission === 'granted') {
          new Notification('SnowOps: GPS не поступает', { body: 'Откройте приложение и проверьте геолокацию.' })
        }
      }
    }, 15000)
    const visibility = () => {
      if (document.visibilityState === 'visible') void acquireWakeLock()
      else setTrackingWarning('SnowOps скрыт. На заблокированном экране браузер может перестать передавать GPS.')
    }
    document.addEventListener('visibilitychange', visibility)
    return () => {
      window.clearInterval(heartbeat)
      window.clearInterval(watchdog)
      document.removeEventListener('visibilitychange', visibility)
      releaseWakeLock()
    }
  }, [session?.status, session?.driverConsentAcceptedAt, session?.startedAt, pendingCommand, acquireWakeLock, releaseWakeLock, stopTrackingLocally, load])

  useEffect(() => {
    if (session?.status === 'ACTIVE' && session.driverConsentAcceptedAt && !pendingCommand) { startWatch(); void startMediaCapture() }
    const synchronize = async () => {
      const command = await readDriverCommand(queueKey)
      if (command) await flushPendingCommand(command)
      else {
        await flush(session?.endedAt)
        await flushEvidence()
        if (session?.status === 'COMPLETED') await reportSyncState(true, session)
      }
    }
    void synchronize()
    const timer = window.setInterval(() => void synchronize(), 5000)
    const beforeUnload = (event: BeforeUnloadEvent) => {
      if (session?.status === 'ACTIVE' && !pendingCommand) { event.preventDefault(); event.returnValue = '' }
    }
    window.addEventListener('beforeunload', beforeUnload); window.addEventListener('online', synchronize)
    return () => {
      window.clearInterval(timer); window.removeEventListener('beforeunload', beforeUnload); window.removeEventListener('online', synchronize)
      trackingGeneration.current += 1
      if (watchId.current != null) navigator.geolocation.clearWatch(watchId.current)
      watchId.current = null; stopCamera(); releaseWakeLock()
    }
  }, [session, pendingCommand, queueKey, flush, flushEvidence, flushPendingCommand, reportSyncState, startWatch, startMediaCapture, stopCamera, releaseWakeLock])

  const { synchronizeNow, downloadRecovery, deleteRecovery, recoveryExported, recoveryReceipt, confirmRecoverySaved } = useDriverTerminalRecovery({
    session,
    queueKey,
    setBusy,
    setMessage,
    setPendingCommand,
    stopTrackingLocally,
    flush,
    flushEvidence,
    flushPendingCommand,
    reportSyncState,
    refreshQueueStatus,
  })

  const acceptConsentIfNeeded = async () => {
    if (session?.driverConsentAcceptedAt) return
    if (!consentAccepted || !consentName.trim()) {
      throw new Error('Перед стартом нужно указать имя водителя и подтвердить фиксацию геолокации только на время выезда.')
    }
    const updated = await post<DriverSession>('/api/driver/session/consent', { driverName: consentName.trim(), accepted: true })
    setSession(updated)
    return updated
  }

  const start = async () => {
    setBusy('start'); setMessage('')
    try {
      const preflight = await driverPreflight({ requestPersistence: true })
      setPreflightIssues(preflight.issues)
      setPreflightWarnings(preflight.warnings)
      setStorageFreeBytes(preflight.storageFreeBytes)
      setStoragePersistent(preflight.storagePersistent)
      if (!preflight.ok) throw new Error(`Устройство не готово к выезду: ${preflight.issues.join(' ')}`)
      if ('Notification' in window && Notification.permission === 'default') void Notification.requestPermission()
      if (session?.mediaCaptureEnabled) {
        const cameraReady = await ensureCamera()
        if (!cameraReady) {
          const continueWithoutMedia = window.confirm(
            'Для этого выезда включена медиафиксация, но камера недоступна. Продолжить без автоматической фотофиксации? Администратор увидит, что медиа не поступили.'
          )
          if (!continueWithoutMedia) throw new Error('Старт отменён: камера для медиафиксации недоступна.')
        }
      }
      const consentSession = await acceptConsentIfNeeded()
      const current = consentSession || session
      if (current?.status === 'ACTIVE') {
        await load(); startWatch()
      } else {
        setSession(await post('/api/driver/session/start')); startWatch()
      }
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось начать') }
    finally { setBusy('') }
  }

  const pause = async () => {
    setBusy('pause'); setMessage('')
    try { await queueLifecycleCommand('PAUSE') }
    catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось сохранить команду паузы') }
    finally { setBusy('') }
  }

  const complete = async () => {
    setBusy('complete'); setMessage('')
    try { await queueLifecycleCommand('COMPLETE') }
    catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось сохранить завершение выезда') }
    finally { setBusy('') }
  }

  const simulate = async () => {
    setBusy('demo'); setMessage('')
    try {
      const result = await post<{ accepted: number }>('/api/driver/session/simulate-test-route')
      await load(); setMessage(`Кабинетный маршрут создан: ${result.accepted} GPS-точек по реальным сегментам плана.`)
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось создать тестовый маршрут') }
    finally { setBusy('') }
  }

  const createTestFrame = async () => {
    setBusy('test-frame'); setMessage('')
    try {
      const canvas = document.createElement('canvas'); canvas.width = 1280; canvas.height = 720
      const context = canvas.getContext('2d')
      if (!context) throw new Error('Canvas недоступен')
      context.fillStyle = '#163f35'; context.fillRect(0, 0, canvas.width, canvas.height)
      context.fillStyle = '#ffffff'; context.font = 'bold 58px sans-serif'; context.fillText('ТЕСТОВЫЙ КАДР SNOWOPS', 80, 280)
      context.fillStyle = '#b9d6cb'; context.font = '34px sans-serif'; context.fillText('Не является подтверждением реальной уборки', 80, 350)
      context.font = '28px sans-serif'; context.fillText(new Date().toLocaleString('ru-RU', { timeZone: session?.settlementTimezone }), 80, 420)
      const blob = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, 'image/png'))
      if (!blob) throw new Error('Не удалось сформировать тестовый кадр')
      await storeEvidence(blob, 'PHOTO'); setMessage('Тестовый кадр отправлен на модерацию. Он явно помечен и не доказывает уборку.')
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось создать тестовый кадр') }
    finally { setBusy('') }
  }

  if (loading) return <Loading label="Открываем задание" />
  if (!session) return <main className="driver-page"><div className="driver-card"><h1>Ссылка недействительна</h1><p>{message}</p></div></main>

  const elapsed = elapsedSessionMinutes(session.startedAt)
  const isTest = session.sessionMode === 'TEST'
  return <main className="driver-page">
    <header><div className="login-brand"><span className="brand-mark">S</span><b>SnowOps</b></div><StatusPill status={session.status} pulse={session.status === 'ACTIVE'} /></header>
    <section className="driver-card">
      <p className="eyebrow">{isTest ? 'Тестовый доказательный маршрут' : 'Задание на уборку'}</p><h1>{session.settlementName}</h1><p className="driver-reason">{session.reason}</p>
      <div className="driver-facts"><div><small>План</small><strong>{session.planName || 'Активные зимние дороги'}</strong></div><div><small>Техника</small><strong>{session.vehicleName || 'Не указана'}</strong></div></div>
      {session.plannedComment && <div className="note-box"><b>Комментарий ответственного</b><p>{session.plannedComment}</p></div>}

      <DriverDeviceReadiness issues={preflightIssues} warnings={preflightWarnings} />
      {pendingCommand && <DriverPendingCommandPanel command={pendingCommand} timezone={session.settlementTimezone}
        gpsBuffered={buffered} mediaBuffered={mediaBuffered} busy={!!busy} online={online}
        onRetry={() => void flushPendingCommand()} />}

      {recoveryCommandPresent && !pendingCommand && !['COMPLETED', 'REVIEWED', 'PUBLISHED', 'CANCELLED'].includes(session.status) && <div className="alert alert-warning" role="alert">
        <b>На телефоне сохранена недоставленная команда</b>
        <p>Она больше не отправляется автоматически и не будет перезаписана новой паузой или завершением. Сохраните recovery-пакет и разберите его с ответственным.</p>
        <div className="driver-actions"><button className="button button-ghost" onClick={() => void downloadRecovery()} disabled={!!busy}>Скачать recovery-пакет</button>
          <button className="button button-danger" onClick={() => void deleteRecovery()} disabled={!!busy || !recoveryExported}>Удалить после разбора</button></div>
      </div>}

      {session.status === 'PLANNED' && <>
        <DriverConsentPanel session={session} name={consentName} accepted={consentAccepted} onName={setConsentName} onAccepted={setConsentAccepted} />
        {session.mediaCaptureEnabled && <div className="media-consent"><b>Автофиксация включена</b><p>{session.mediaNotice}</p></div>}
        <button className="button button-primary driver-main-button" onClick={start} disabled={!!busy || preflightIssues.length > 0 || (!session.driverConsentAcceptedAt && (!consentAccepted || !consentName.trim()))}>{isTest ? 'Начать тестовый проезд' : 'Начать уборку'}</button>
      </>}
      {session.status === 'ACTIVE' && !session.driverConsentAcceptedAt && <>
        <DriverConsentPanel session={session} name={consentName} accepted={consentAccepted} onName={setConsentName} onAccepted={setConsentAccepted} />
        <button className="button button-primary driver-main-button" onClick={start} disabled={!!busy || preflightIssues.length > 0 || !consentAccepted || !consentName.trim()}>Подтвердить и начать GPS</button>
      </>}
      {session.status === 'ACTIVE' && session.driverConsentAcceptedAt && !pendingCommand && <>
        <div className="driver-timer"><small>Время с начала</small><strong>{Math.floor(elapsed / 60).toString().padStart(2, '0')}:{(elapsed % 60).toString().padStart(2, '0')}</strong></div>
<DriverGpsStatus state={gpsState} accepted={session.gpsPointsReceived} buffered={buffered} blocked={gpsBlocked} />
        <DriverSyncStatus timezone={session.settlementTimezone} lastLocalGpsAt={lastLocalGpsAt}
          oldestLocalGpsAt={oldestLocalGpsAt} lastServerGpsAt={lastServerGpsAt || session.lastGpsAt}
          storageFreeBytes={storageFreeBytes} storagePersistent={storagePersistent} gpsBuffered={buffered}
          mediaBuffered={mediaBuffered} mediaBufferedBytes={mediaBufferedBytes} online={online}
          busy={busy === 'sync'} onSync={() => void synchronizeNow()} />
        <DriverMediaStatus enabled={session.mediaCaptureEnabled} cameraState={cameraState} videoRef={videoRef}
          photoIntervalSeconds={session.photoIntervalSeconds} videoCaptureEnabled={session.videoCaptureEnabled}
          videoClipSeconds={session.videoClipSeconds} evidenceReceived={session.evidenceReceived} buffered={mediaBuffered} blocked={mediaBlocked}
          onStart={() => void startMediaCapture()} />
        <label className="driver-comment">Комментарий водителя, если есть<textarea rows={3} value={driverComment} onChange={event => setDriverComment(event.target.value)} placeholder="Например: на улице Центральной мешала припаркованная машина" /></label>
        <div className="driver-actions"><button className="button button-ghost" onClick={pause} disabled={!!busy || !!pendingCommand}>Пауза — не считать время</button><button className="button button-primary" onClick={complete} disabled={!!busy || !!pendingCommand}>{isTest ? 'Завершить тест' : 'Завершить уборку'}</button></div>
        {isTest && testRouteEnabled && <div className="test-tools"><button className="demo-route" onClick={simulate} disabled={!!busy}>Кабинетная проверка: пройти весь зимний план без поездки</button>
          {session.mediaCaptureEnabled && <button className="demo-route" onClick={createTestFrame} disabled={!!busy}>Создать явно помеченный тестовый кадр</button>}</div>}
      </>}
      {session.status === 'PAUSED' && !pendingCommand && <><label className="driver-comment">Комментарий водителя, если есть<textarea rows={3} value={driverComment} onChange={event => setDriverComment(event.target.value)} placeholder="Например: на улице Центральной мешала припаркованная машина" /></label>
        <div className="driver-actions"><button className="button button-primary driver-main-button" onClick={start} disabled={!!busy || !!pendingCommand}>Продолжить учёт времени</button><button className="button button-ghost" onClick={complete} disabled={!!busy || !!pendingCommand}>Завершить</button></div></>}
      {(['COMPLETED', 'REVIEWED', 'PUBLISHED'] as string[]).includes(session.status) && <div className="driver-complete"><span>✓</span><h2>{isTest ? 'Тест зафиксирован' : 'Работа зафиксирована'}</h2><p>Завершено: {formatDate(session.endedAt, session.settlementTimezone)}. Ответственный проверит GPS, кадры, время и расчётную стоимость.</p>
        <DriverRecoveryPanel session={session} gpsBuffered={buffered} mediaBuffered={mediaBuffered}
          mediaBufferedBytes={mediaBufferedBytes} gpsBlocked={gpsBlocked} mediaBlocked={mediaBlocked} hasRecoveryCommand={recoveryCommandPresent} lastLocalGpsAt={lastLocalGpsAt} oldestLocalGpsAt={oldestLocalGpsAt}
          lastServerGpsAt={lastServerGpsAt} storageFreeBytes={storageFreeBytes} storagePersistent={storagePersistent}
          online={online} busy={busy} onSync={() => void synchronizeNow()} onExport={() => void downloadRecovery()}
          onDelete={() => void deleteRecovery()} recoveryExported={recoveryExported} recoveryReceipt={recoveryReceipt} onConfirmSaved={confirmRecoverySaved} />
      </div>}
      {session.status === 'CANCELLED' && <div className="driver-complete"><span>×</span><h2>Выезд отменён</h2><p>Новые GPS-точки и кадры больше не записываются.</p>
        <DriverRecoveryPanel session={session} gpsBuffered={buffered} mediaBuffered={mediaBuffered}
          mediaBufferedBytes={mediaBufferedBytes} gpsBlocked={gpsBlocked} mediaBlocked={mediaBlocked} hasRecoveryCommand={recoveryCommandPresent} lastLocalGpsAt={lastLocalGpsAt} oldestLocalGpsAt={oldestLocalGpsAt}
          lastServerGpsAt={lastServerGpsAt} storageFreeBytes={storageFreeBytes} storagePersistent={storagePersistent}
          online={online} busy={busy} onSync={() => void synchronizeNow()} onExport={() => void downloadRecovery()}
          onDelete={() => void deleteRecovery()} recoveryExported={recoveryExported} recoveryReceipt={recoveryReceipt} onConfirmSaved={confirmRecoverySaved} />
      </div>}
      {trackingWarning && <div className="alert alert-warning" role="alert">{trackingWarning}</div>}
      {message && <div className="alert" role="alert">{message}</div>}
      <p className="privacy-line">◉ {session.privacyNotice}{session.mediaCaptureEnabled ? ` ${session.mediaNotice}` : ''}</p>
    </section>
  </main>
}
