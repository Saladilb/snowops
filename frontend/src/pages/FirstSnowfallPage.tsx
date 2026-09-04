import { type FormEvent, type ReactNode, useEffect, useMemo, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { api, post } from '../api'
import { AppShell } from '../components/AppShell'
import { Loading } from '../components/Loading'
import { StatusPill } from '../components/StatusPill'
import { formatDate, formatMoney, statusLabel } from '../format'
import { copyText, sharePublicResult } from '../publicShare'
import type { Activation, Settlement, TelegramPairing } from '../types'

function Step({ done, title, text, children }: { done: boolean; title: string; text: string; children?: ReactNode }) {
  return <article className={done ? 'activation-step activation-step-done' : 'activation-step'}>
    <span className="activation-step-mark">{done ? '✓' : '○'}</span>
    <div><h3>{title}</h3><p>{text}</p>{children && <div className="activation-step-actions">{children}</div>}</div>
  </article>
}

export function FirstSnowfallPage() {
  const { id = '' } = useParams()
  const [settlement, setSettlement] = useState<Settlement | null>(null)
  const [activation, setActivation] = useState<Activation | null>(null)
  const [telegram, setTelegram] = useState<TelegramPairing | null>(null)
  const [contractorName, setContractorName] = useState('Зимняя уборка')
  const [driverName, setDriverName] = useState('')
  const [driverPhone, setDriverPhone] = useState('')
  const [vehicleName, setVehicleName] = useState('Трактор')
  const [hourlyRateRub, setHourlyRateRub] = useState(1500)
  const [reason, setReason] = useState('Проверка уборки после первого снегопада')
  const [busy, setBusy] = useState('')
  const [message, setMessage] = useState('')

  const load = async () => {
    const [settlementData, activationData, telegramData] = await Promise.all([
      api<Settlement>(`/api/settlements/${id}`),
      api<Activation>(`/api/settlements/${id}/activation`),
      api<TelegramPairing>(`/api/settlements/${id}/telegram-pairing`),
    ])
    setSettlement(settlementData); setActivation(activationData); setTelegram(telegramData)
  }

  useEffect(() => { void load().catch(error => setMessage(error instanceof Error ? error.message : 'Не удалось открыть быстрый запуск')) }, [id])

  const execute = async (key: string, action: () => Promise<unknown>) => {
    setBusy(key); setMessage('')
    try { await action(); await load() }
    catch (error) { setMessage(error instanceof Error ? error.message : 'Действие не выполнено') }
    finally { setBusy('') }
  }

  const bootstrap = (event: FormEvent) => {
    event.preventDefault()
    void execute('bootstrap', () => post(`/api/settlements/${id}/activation/bootstrap`, {
      contractorName, driverName, driverPhone, vehicleName, hourlyRateRub,
    }))
  }

  const firstRun = (event: FormEvent) => {
    event.preventDefault()
    void execute('first-run', () => post(`/api/settlements/${id}/activation/first-run`, { reason, driverName, hourlyRateRub }))
  }

  const copy = async (value: string, success: string) => {
    await copyText(new URL(value, window.location.origin).toString())
    setMessage(success)
  }

  const coverage = useMemo(() => {
    const values = activation?.firstSession?.coverage || []
    if (!values.length) return null
    const confirmed = values.filter(item => item.finalStatus === 'COVERED').length
    const partial = values.filter(item => item.finalStatus === 'PARTIALLY_COVERED').length
    const unresolved = values.length - confirmed - partial
    const percent = Math.round(values.reduce((sum, item) => sum + (item.coveragePercent || 0), 0) / values.length)
    return { confirmed, partial, unresolved, percent, total: values.length }
  }, [activation])

  if (!settlement || !activation || !telegram) return <AppShell><Loading label="Готовим первый снегопад" /></AppShell>

  const session = activation.firstSession
  const publicReportUrl = session?.reports.find(item => item.type === 'PUBLIC' && item.status === 'PUBLISHED')?.publicUrl
  const minimumReady = activation.planReady && activation.resourcesReady && activation.seasonReady

  return <AppShell settlementName={settlement.name} settlementId={settlement.id}>
    <div className="page-head activation-head"><div><p className="eyebrow">Быстрый запуск</p><h1>Первый снегопад</h1>
      <p>Подключите территорию, передайте водителю одну ссылку и получите первый реальный результат без сложного внедрения.</p></div>
      <div className="activation-progress"><strong>{activation.completedSteps}/{activation.totalSteps}</strong><span>готово</span></div></div>

    {message && <div className={message.includes('скопирована') || message.includes('готов') ? 'alert alert-success' : 'alert alert-error'}>{message}</div>}

    {!activation.campaignId && <section className="panel activation-hero"><div><p className="eyebrow">Один реальный выезд</p><h2>Проверим SnowOps на вашей территории</h2>
      <p>Существующая сложная логика останется внутри. На поверхности будет только карта, водительская ссылка, результат и публикация жителям.</p></div>
      <button className="button button-primary" disabled={!!busy} onClick={() => void execute('start', () => post(`/api/settlements/${id}/activation/start`, { source: 'DIRECT' }))}>Начать быстрый запуск</button></section>}

    <div className="activation-layout">
      <section className="panel activation-steps"><div className="panel-head"><div><p className="eyebrow">Минимальный путь</p><h2>Что осталось</h2></div><StatusPill status={activation.status} /></div>
        <Step done={activation.roadsReady} title="Территория" text={activation.roadsReady ? `${activation.roadsCount} зимних дорог, приоритетных — ${activation.priorityRoadsCount}` : 'Импортируйте дороги из OSM или добавьте их на карте.'}>
          <Link className="button button-secondary" to={`/admin/settlements/${id}/map`}>{activation.roadsReady ? 'Проверить дороги' : 'Добавить дороги'}</Link>
        </Step>
        <Step done={minimumReady} title="План, техника и сезон" text={minimumReady ? 'Минимальная конфигурация собрана автоматически.' : 'SnowOps создаст план из всех зимних дорог, одну машину, подрядчика и активный сезон.'}>
          {activation.roadsReady && !minimumReady && <form className="activation-inline-form" onSubmit={bootstrap}>
            <label>Подрядчик<input value={contractorName} onChange={event => setContractorName(event.target.value)} /></label>
            <label>Техника<input value={vehicleName} onChange={event => setVehicleName(event.target.value)} /></label>
            <label>Водитель<input value={driverName} onChange={event => setDriverName(event.target.value)} placeholder="Можно указать позже" /></label>
            <label>Телефон<input value={driverPhone} onChange={event => setDriverPhone(event.target.value)} placeholder="Необязательно" /></label>
            <label>Примерная ставка, ₽/ч<input type="number" min="1" value={hourlyRateRub} onChange={event => setHourlyRateRub(Number(event.target.value))} /></label>
            <button className="button button-primary" disabled={busy === 'bootstrap'}>{busy === 'bootstrap' ? 'Готовим…' : 'Подготовить автоматически'}</button>
          </form>}
        </Step>
        <Step done={activation.telegramReady} title="Telegram председателя" text={activation.telegramReady ? `Подключён получатель ${telegram.targetMask || ''}` : 'Отчёт после выезда придёт автоматически, без постоянного входа в админку.'}>
          {!activation.telegramReady && telegram.configured && !telegram.deepLink && <button className="button button-secondary" disabled={busy === 'telegram'} onClick={() => {
            setBusy('telegram'); setMessage('')
            void post<TelegramPairing>(`/api/settlements/${id}/telegram-pairing`)
              .then(setTelegram)
              .catch(error => setMessage(error instanceof Error ? error.message : 'Не удалось создать ссылку'))
              .finally(() => setBusy(''))
          }}>Получить ссылку подключения</button>}
          {telegram.deepLink && <><a className="button button-primary" href={telegram.deepLink} target="_blank" rel="noreferrer">Открыть Telegram-бота</a>
            <button className="button button-ghost" onClick={() => void load()}>Проверить подключение</button>
            <small>Ссылка действует до {formatDate(telegram.expiresAt)} и используется один раз.</small></>}
          {!activation.telegramReady && !telegram.configured && <div className="alert">Бот ещё не настроен на сервере. Быстрый запуск можно продолжить, а Telegram подключить после задания трёх переменных окружения.</div>}
        </Step>
        <Step done={activation.firstRunReady} title="Первый выезд" text={session ? `${session.vehicleName || 'Техника'} · ${statusLabel[session.status] || session.status}` : 'Создайте TEST-выезд. Он не попадёт в официальные сезонные показатели.'}>
          {minimumReady && !session && <form className="activation-inline-form activation-run-form" onSubmit={firstRun}>
            <label className="field-wide">Причина<input value={reason} onChange={event => setReason(event.target.value)} required /></label>
            <label>Водитель<input value={driverName} onChange={event => setDriverName(event.target.value)} /></label>
            <button className="button button-primary" disabled={busy === 'first-run'}>{busy === 'first-run' ? 'Создаём…' : 'Создать первый выезд'}</button>
          </form>}
          {session?.driverPath && <><button className="button button-primary" onClick={() => void copy(session.driverPath!, 'Водительская ссылка скопирована.')}>Скопировать ссылку водителю</button>
            <a className="button button-ghost" href={session.driverPath} target="_blank" rel="noreferrer">Открыть как водитель</a></>}
          {session && <Link className="button button-secondary" to={`/admin/work-sessions/${session.id}`}>Открыть выезд</Link>}
        </Step>
        <Step done={activation.resultReady} title="Результат" text={activation.resultReady ? 'Покрытие рассчитано; результат можно проверить и опубликовать.' : 'После завершения система рассчитает покрытие и стоимость автоматически.'}>
          {session && activation.resultReady && <Link className="button button-primary" to={`/admin/work-sessions/${session.id}`}>{session.status === 'COMPLETED' ? 'Проверить результат' : 'Открыть результат'}</Link>}
          {session?.status === 'PUBLISHED' && publicReportUrl && <><a className="button button-secondary" href={publicReportUrl} target="_blank" rel="noreferrer">Открыть для жителей</a>
            <button className="button button-primary" onClick={() => void sharePublicResult(settlement.publicSlug, publicReportUrl, session.id).then(result => { if (result) setMessage(result) }).catch(error => setMessage(error instanceof Error ? error.message : 'Не удалось подготовить отправку'))}>Отправить жителям</button>
            <button className="button button-ghost" onClick={() => void copy(publicReportUrl, 'Публичная ссылка скопирована.')}>Скопировать ссылку</button></>}
          {session?.status === 'PUBLISHED' && !['INTEREST_CONFIRMED', 'COMMERCIAL_REVIEW', 'CONTRACTED', 'SEASON_ACTIVE'].includes(activation.status) && <button className="button button-primary" disabled={busy === 'convert'} onClick={() => void execute('convert', () => post(`/api/settlements/${id}/activation/convert`))}>{busy === 'convert' ? 'Фиксируем…' : `Запросить продолжение · ${formatMoney(activation.seasonOfferRub)}`}</button>}
        </Step>
      </section>

      <aside className="activation-side">
        <section className="panel activation-next"><p className="eyebrow">Следующее действие</p><h2>{activation.nextAction}</h2>
          <Link className="button button-primary" to={activation.nextActionPath}>Перейти</Link></section>
        <section className="panel activation-result"><p className="eyebrow">Первый результат</p>
          {!session && <p>Здесь появится краткий итог уборки, который затем можно отправить жителям.</p>}
          {session && <><h2>{statusLabel[session.status] || session.status}</h2><dl>
            <dt>Выезд</dt><dd>{session.reason}</dd>
            <dt>Покрытие</dt><dd>{coverage ? `${coverage.percent}% · ${coverage.confirmed}/${coverage.total} очищено` : 'Ещё не рассчитано'}</dd>
            <dt>Не решено</dt><dd>{coverage?.unresolved ?? '—'}</dd>
            <dt>Стоимость</dt><dd>{formatMoney(session.cost?.approvedAmountRub ?? session.cost?.calculatedAmountRub)}</dd>
            <dt>GPS</dt><dd>{session.gpsHealthStatus || 'UNKNOWN'}</dd>
          </dl></>}
        </section>
        <section className="panel activation-offer"><p className="eyebrow">После успешного пилота</p><h2>{formatMoney(activation.seasonOfferRub)} за сезон</h2><p>{activation.offerTerms}</p>{activation.offerValidUntil && <small>Ориентир зафиксирован до {formatDate(activation.offerValidUntil)}</small>}<strong>{activation.status === 'SEASON_ACTIVE' ? 'Сезон активирован после подтверждения договора' : ['INTEREST_CONFIRMED', 'COMMERCIAL_REVIEW', 'CONTRACTED'].includes(activation.status) ? 'Интерес зафиксирован; договор и счёт подтверждаются отдельно' : 'Оплата сейчас не списывается'}</strong></section>
        <section className="panel activation-promise"><strong>Условие ценности</strong><p>Если после реальной уборки нет понятной карты и готового результата — клиент не должен покупать сезон.</p></section>
      </aside>
    </div>
  </AppShell>
}
