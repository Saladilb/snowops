import { useState } from 'react'
import { post } from '../../api'
import type { FinancialDispute, OperationIncident } from '../../types'
import { incidentLabels, materialLabels } from './operationLabels'

interface SessionOption { id: string; vehicleName?: string }

export function MaterialForm({ operationId, sessions, onSaved }: { operationId: string; sessions: SessionOption[]; onSaved: () => Promise<void> }) {
  const [type, setType] = useState('SAND')
  const [quantity, setQuantity] = useState(1)
  const [unit, setUnit] = useState('т')
  const [amount, setAmount] = useState(0)
  const [sessionId, setSessionId] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  return <form className="inline-form" onSubmit={async event => {
    event.preventDefault(); setBusy(true); setError('')
    try {
      await post(`/api/operations/${operationId}/materials`, {
        workSessionId: sessionId || null, materialType: type, quantity, unit: unit.trim(),
        totalAmountRub: amount > 0 ? amount : null, comment: null,
      })
      setQuantity(1); setAmount(0); await onSaved()
    } catch (caught) { setError(caught instanceof Error ? caught.message : 'Не удалось добавить материал') }
    finally { setBusy(false) }
  }}>
    <select aria-label="Тип материала" value={type} onChange={event => setType(event.target.value)}>{Object.entries(materialLabels).map(([value, label]) => <option value={value} key={value}>{label}</option>)}</select>
    <input aria-label="Количество" type="number" min="0.001" step="0.001" value={quantity} onChange={event => setQuantity(Number(event.target.value))} />
    <input aria-label="Единица измерения" value={unit} maxLength={40} onChange={event => setUnit(event.target.value)} />
    <input aria-label="Сумма" type="number" min="0" value={amount} onChange={event => setAmount(Number(event.target.value))} placeholder="Сумма, ₽" />
    <select aria-label="Связанный выезд" value={sessionId} onChange={event => setSessionId(event.target.value)}><option value="">Общая операция</option>{sessions.map(item => <option value={item.id} key={item.id}>{item.vehicleName || item.id}</option>)}</select>
    <button className="button button-secondary" disabled={busy || quantity <= 0 || !unit.trim()}>{busy ? 'Добавляем…' : 'Добавить'}</button>
    {error && <small className="field-error" role="alert">{error}</small>}
  </form>
}

export function IncidentForm({ operationId, sessions, onSaved }: { operationId: string; sessions: SessionOption[]; onSaved: () => Promise<void> }) {
  const [type, setType] = useState('SNOWDRIFT')
  const [description, setDescription] = useState('')
  const [sessionId, setSessionId] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  return <form className="inline-form" onSubmit={async event => {
    event.preventDefault(); setBusy(true); setError('')
    try {
      await post(`/api/operations/${operationId}/incidents`, {
        workSessionId: sessionId || null, incidentType: type,
        description: description.trim(), occurredAt: new Date().toISOString(),
      })
      setDescription(''); await onSaved()
    } catch (caught) { setError(caught instanceof Error ? caught.message : 'Не удалось зафиксировать инцидент') }
    finally { setBusy(false) }
  }}>
    <select aria-label="Тип инцидента" value={type} onChange={event => setType(event.target.value)}>{Object.entries(incidentLabels).map(([value, label]) => <option value={value} key={value}>{label}</option>)}</select>
    <input aria-label="Описание инцидента" required maxLength={2000} value={description} onChange={event => setDescription(event.target.value)} placeholder="Что произошло" />
    <select aria-label="Связанный выезд" value={sessionId} onChange={event => setSessionId(event.target.value)}><option value="">Общая операция</option>{sessions.map(item => <option value={item.id} key={item.id}>{item.vehicleName || item.id}</option>)}</select>
    <button className="button button-secondary" disabled={busy || !description.trim()}>{busy ? 'Сохраняем…' : 'Зафиксировать'}</button>
    {error && <small className="field-error" role="alert">{error}</small>}
  </form>
}

export function IncidentResolution({ item, onSaved }: { item: OperationIncident; onSaved: () => Promise<void> }) {
  const [open, setOpen] = useState(false)
  const [resolution, setResolution] = useState(item.resolution || '')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const submit = async () => {
    if (!resolution.trim()) return
    setBusy(true); setError('')
    try {
      await post(`/api/incidents/${item.id}/resolve`, { status: 'RESOLVED', resolution: resolution.trim(), expectedVersion: item.version })
      setOpen(false); await onSaved()
    } catch (caught) { setError(caught instanceof Error ? caught.message : 'Не удалось закрыть инцидент') }
    finally { setBusy(false) }
  }
  if (!open) return <button type="button" className="button button-ghost" onClick={() => setOpen(true)}>Закрыть</button>
  return <div className="table-action-form"><textarea rows={3} maxLength={2000} value={resolution} onChange={event => setResolution(event.target.value)} placeholder="Как устранён инцидент" aria-label="Решение по инциденту" />
    {error && <small className="field-error">{error}</small>}<div className="head-actions"><button type="button" className="button button-secondary" disabled={busy || !resolution.trim()} onClick={() => void submit()}>{busy ? 'Сохраняем…' : 'Подтвердить'}</button><button type="button" className="button button-ghost" disabled={busy} onClick={() => setOpen(false)}>Отмена</button></div></div>
}

export function DisputeActions({ item, onSaved }: { item: FinancialDispute; onSaved: () => Promise<void> }) {
  const [mode, setMode] = useState<'RESOLVED' | 'REJECTED' | null>(null)
  const [resolution, setResolution] = useState(item.resolution || '')
  const [amount, setAmount] = useState(item.resolvedAmountRub ?? item.claimedAmountRub ?? item.calculatedAmountRub ?? 0)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const submit = async () => {
    if (!item.id || !mode || !resolution.trim() || (mode === 'RESOLVED' && (!Number.isFinite(Number(amount)) || Number(amount) < 0))) return
    setBusy(true); setError('')
    try {
      await post(`/api/financial-disputes/${item.id}/resolve`, { status: mode, resolution: resolution.trim(), resolvedAmountRub: mode === 'RESOLVED' ? Number(amount) : null, expectedVersion: item.version })
      setMode(null); await onSaved()
    } catch (caught) { setError(caught instanceof Error ? caught.message : 'Не удалось сохранить решение') }
    finally { setBusy(false) }
  }
  if (!mode) return <div className="head-actions"><button type="button" className="button button-secondary" onClick={() => setMode('RESOLVED')}>{item.status === 'PENDING_SECOND_APPROVAL' ? 'Второе подтверждение' : 'Урегулировать'}</button><button type="button" className="button button-ghost" onClick={() => setMode('REJECTED')}>Отклонить</button></div>
  return <div className="table-action-form">
    <strong>{mode === 'RESOLVED' ? 'Урегулирование' : 'Отклонение требования'}</strong>
    {mode === 'RESOLVED' && <label>Итоговая сумма, ₽<input type="number" min="0" max="1000000000" value={amount} onChange={event => setAmount(Number(event.target.value))} /></label>}
    <label>Основание<textarea rows={3} maxLength={2000} value={resolution} onChange={event => setResolution(event.target.value)} /></label>
    {error && <small className="field-error">{error}</small>}<div className="head-actions"><button type="button" className="button button-secondary" disabled={busy || !resolution.trim()} onClick={() => void submit()}>{busy ? 'Сохраняем…' : 'Сохранить решение'}</button><button type="button" className="button button-ghost" disabled={busy} onClick={() => setMode(null)}>Отмена</button></div>
  </div>
}
