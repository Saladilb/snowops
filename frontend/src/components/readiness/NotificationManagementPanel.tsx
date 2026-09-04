import { useMemo, useState, type FormEvent } from 'react'
import { post, put, remove } from '../../api'
import { formatDate } from '../../format'
import type { NotificationDelivery, NotificationEventCategory, NotificationQueueSummary, NotificationStatus, NotificationTarget } from '../../types'

const categories: NotificationEventCategory[] = ['OPERATIONS', 'DRIVER', 'GPS', 'REPORTS', 'FINANCE', 'INCIDENTS', 'SYSTEM']
const labels: Record<NotificationEventCategory, string> = { OPERATIONS: 'Операции и сезоны', DRIVER: 'Водитель и выезды', GPS: 'GPS', REPORTS: 'Отчёты', FINANCE: 'Финансы', INCIDENTS: 'Инциденты', SYSTEM: 'Система' }
const statuses: NotificationStatus[] = ['PENDING', 'RETRY', 'SENDING', 'FAILED', 'DELIVERED', 'CANCELLED']

export function NotificationManagementPanel({ settlementId, targets, deliveries, summary, busy, run }: {
  settlementId: string; targets: NotificationTarget[]; deliveries: NotificationDelivery[]; summary: NotificationQueueSummary | null; busy: string
  run: (key: string, action: () => Promise<unknown>) => Promise<void>
}) {
  const [channel, setChannel] = useState<'TELEGRAM' | 'WEBHOOK'>('TELEGRAM'); const [status, setStatus] = useState<NotificationStatus | 'ALL'>('ALL')
  const [name, setName] = useState(''); const [destination, setDestination] = useState(''); const [secret, setSecret] = useState('')
  const [selected, setSelected] = useState<NotificationEventCategory[]>(['OPERATIONS', 'DRIVER', 'GPS', 'REPORTS', 'FINANCE', 'INCIDENTS'])
  const loadedCounts = useMemo(() => Object.fromEntries(statuses.map(item => [item, deliveries.filter(row => row.status === item).length])), [deliveries])
  const counts: Record<NotificationStatus, number> = summary ? { PENDING: summary.pending, RETRY: summary.retry, SENDING: summary.sending, FAILED: summary.failed, DELIVERED: summary.delivered, CANCELLED: summary.cancelled } : loadedCounts as Record<NotificationStatus, number>
  const visible = status === 'ALL' ? deliveries : deliveries.filter(item => item.status === status)
  const submit = (event: FormEvent) => { event.preventDefault(); void run('notification-create', async () => {
    await post(`/api/settlements/${settlementId}/notification-targets`, { channel, name, destination, secret: secret || null, eventCategories: selected, enabled: true })
    setName(''); setDestination(''); setSecret('')
  }) }
  const toggle = (value: NotificationEventCategory) => setSelected(current => current.includes(value) ? current.filter(item => item !== value) : [...current, value])
  return <section className="panel"><div className="panel-head"><div><p className="eyebrow">Уведомления</p><h2>Получатели и очередь доставки</h2></div><span>{targets.filter(item => item.enabled).length} включено</span></div>
    <p className="muted">Доставка at-least-once: редкий повтор возможен, если внешний сервис принял сообщение, а SnowOps не успел сохранить ответ. Отключение — best effort и не отзывает уже принятый внешний запрос.</p>
    <form className="form-grid" onSubmit={submit}><label>Канал<select value={channel} onChange={e => setChannel(e.target.value as typeof channel)}><option>TELEGRAM</option><option>WEBHOOK</option></select></label>
      <label>Название<input value={name} onChange={e => setName(e.target.value)} required maxLength={255} /></label>
      <label>{channel === 'TELEGRAM' ? 'Chat ID' : 'HTTPS webhook'}<input value={destination} onChange={e => setDestination(e.target.value)} required /></label>
      {channel === 'WEBHOOK' && <label>HMAC secret<input type="password" value={secret} onChange={e => setSecret(e.target.value)} required minLength={32} autoComplete="new-password" /></label>}
      <fieldset className="category-fieldset"><legend>События</legend>{categories.map(item => <label key={item}><input type="checkbox" checked={selected.includes(item)} onChange={() => toggle(item)} /> {labels[item]}</label>)}</fieldset>
      <button className="button button-primary" disabled={!!busy || !selected.length}>Добавить получателя</button></form>
    <div className="settings-list">{targets.map(item => <article className="settings-card" key={item.id}><div><strong>{item.name}</strong><p>{item.channel} · {item.destinationMask}</p><small>{item.eventCategories.map(category => labels[category]).join(', ')}</small></div>
      {item.enabled ? <button className="button button-danger" disabled={!!busy} onClick={() => void run(`target-${item.id}`, () => remove(`/api/notification-targets/${item.id}?expectedVersion=${item.version}`))}>Отключить</button> : <button className="button button-secondary" disabled={!!busy} onClick={() => void run(`target-enable-${item.id}`, () => put(`/api/notification-targets/${item.id}`, { channel: item.channel, name: item.name, destination: null, secret: null, eventCategories: item.eventCategories, enabled: true, expectedVersion: item.version }))}>Включить</button>}</article>)}</div>
    <div className="notification-scorecard"><button className={status === 'ALL' ? 'active' : ''} onClick={() => setStatus('ALL')}>Все {summary?.total ?? deliveries.length}</button>{statuses.map(item => <button key={item} className={status === item ? 'active' : ''} onClick={() => setStatus(item)}>{item} {counts[item] || 0}</button>)}</div>
    <p className="muted">Счётчики показывают всю очередь; ниже — последние {deliveries.length} доставок.</p>
    <div className="settings-list">{visible.map(item => <article className={`settings-card delivery-${item.status.toLowerCase()}`} key={item.id}><div><strong>{item.eventType}</strong><p>{item.status} · {item.destinationMask} · попыток {item.attempts}</p>
      <small>Создано {formatDate(item.createdAt)}{item.sendStartedAt ? ` · отправка начата ${formatDate(item.sendStartedAt)}` : ''}{item.deliveredAt ? ` · доставлено ${formatDate(item.deliveredAt)}` : ''}</small>
      <small>{item.payloadRedacted ? `Payload удалён ${item.payloadRedactedAt ? formatDate(item.payloadRedactedAt) : ''}; повтор недоступен.` : item.deadLetterReason || item.lastError || item.cancelledReason || 'Ошибок нет'}</small>
      {item.replayedFromId && <small>Повтор DLQ #{item.replaySequence} от доставки {item.replayedFromId}</small>}
      {item.replayCount > 0 && <small>Создано повторов: {item.replayCount}{item.lastReplayedAt ? ` · последний ${formatDate(item.lastReplayedAt)} пользователем ${item.lastReplayedBy}` : ''}</small>}</div>
      {item.status === 'FAILED' && <button className="button button-secondary" disabled={!!busy || item.payloadRedacted} onClick={() => void run(`delivery-${item.id}`, () => post(`/api/settlements/${settlementId}/notification-deliveries/${item.id}/retry`))}>Создать повтор</button>}</article>)}</div>
    {!visible.length && <div className="empty">Доставок с выбранным статусом нет.</div>}
  </section>
}
