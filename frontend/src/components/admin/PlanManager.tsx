import { type FormEvent, useState } from 'react'
import { put, remove } from '../../api'
import { DecisionDialog } from '../DecisionDialog'
import { statusLabel } from '../../format'
import type { CleaningPlan, RoadSegment } from '../../types'

export function PlanManager({ settlementId, roads, plans, onChanged }: {
  settlementId: string; roads: RoadSegment[]; plans: CleaningPlan[]; onChanged: () => Promise<void>
}) {
  const [selectedId, setSelectedId] = useState(plans.find(item => item.active)?.id || 'new')
  const selected = plans.find(item => item.id === selectedId)
  const [name, setName] = useState(selected?.name || 'Основной зимний план')
  const [description, setDescription] = useState(selected?.description || 'Приоритетный маршрут зимней уборки')
  const [roadIds, setRoadIds] = useState<string[]>(selected?.roadSegmentIds || roads.filter(item => item.winterActive).map(item => item.id))
  const [active, setActive] = useState(selected?.active ?? true)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [archiveOpen, setArchiveOpen] = useState(false)

  const choose = (value: string) => {
    setSelectedId(value)
    const plan = plans.find(item => item.id === value)
    setName(plan?.name || 'Новый зимний план')
    setDescription(plan?.description || '')
    setRoadIds(plan?.roadSegmentIds || roads.filter(item => item.winterActive).map(item => item.id))
    setActive(plan?.active ?? true)
    setMessage('')
  }
  const toggleRoad = (roadId: string) => setRoadIds(current => current.includes(roadId) ? current.filter(id => id !== roadId) : [...current, roadId])
  const submit = async (event: FormEvent) => {
    event.preventDefault()
    if (!roadIds.length) { setMessage('Выберите хотя бы один дорожный сегмент.'); return }
    setBusy(true); setMessage('')
    try {
      const payload = { name, description, active, roadSegmentIds: roadIds }
      const saved = selected ? await put<CleaningPlan>(`/api/cleaning-plans/${selected.id}`, payload)
        : await post<CleaningPlan>(`/api/settlements/${settlementId}/cleaning-plans`, payload)
      setSelectedId(saved.id); setMessage('План сохранён.'); await onChanged()
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось сохранить план') }
    finally { setBusy(false) }
  }
  const archive = async () => {
    if (!selected) return
    setBusy(true); setMessage('')
    try { await remove(`/api/cleaning-plans/${selected.id}`); setActive(false); setArchiveOpen(false); setMessage('План перенесён в архив.'); await onChanged() }
    catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось архивировать план') }
    finally { setBusy(false) }
  }

  return <form className="panel plan-manager" onSubmit={submit}>
    <div className="panel-head"><div><p className="eyebrow">Маршруты уборки</p><h2>Редактор зимних планов</h2></div>
      <select value={selectedId} onChange={event => choose(event.target.value)}><option value="new">+ Новый план</option>{plans.map(plan => <option key={plan.id} value={plan.id}>{plan.active ? '' : '[архив] '}{plan.name}</option>)}</select></div>
    <div className="plan-fields"><label>Название<input value={name} onChange={event => setName(event.target.value)} required /></label>
      <label>Описание<input value={description} onChange={event => setDescription(event.target.value)} /></label>
      <label className="check-field"><input type="checkbox" checked={active} onChange={event => setActive(event.target.checked)} /><span>Доступен для новых выездов</span></label></div>
    <div className="plan-road-grid">{roads.map(road => <label className="plan-road" key={road.id}><input type="checkbox" checked={roadIds.includes(road.id)} onChange={() => toggleRoad(road.id)} />
      <span><b>{road.name}</b><small>{statusLabel[road.priority]} · {Math.round(road.lengthMeters)} м</small></span></label>)}</div>
    {message && <div className={message.includes('сохранён') || message.includes('архив') ? 'alert alert-success' : 'alert alert-error'}>{message}</div>}
    <div className="form-actions"><button className="button button-primary" disabled={busy}>{busy ? 'Сохраняем…' : 'Сохранить план'}</button>
      {selected && selected.active && <button type="button" className="button button-ghost danger-button" disabled={busy} onClick={() => setArchiveOpen(true)}>В архив</button>}</div>
    <DecisionDialog open={archiveOpen} title={`Архивировать план «${selected?.name || ''}»?`} description="План перестанет быть доступен для новых выездов. Старые выезды и их отчёты сохранят связь с этой версией плана." confirmLabel="Перенести в архив" danger busy={busy} onCancel={() => setArchiveOpen(false)} onConfirm={archive} />
  </form>
}


