import { type FormEvent, useEffect, useState } from 'react'
import { useParams } from 'react-router-dom'
import { api, post, put, remove } from '../api'
import { AppShell } from '../components/AppShell'
import { DecisionDialog } from '../components/DecisionDialog'
import { Loading } from '../components/Loading'
import { MapView } from '../components/MapView'
import { statusLabel } from '../format'
import { canManageSettlement } from '../permissions'
import type { AuthUser, Coordinate, OsmRoadPreview, RoadPriority, RoadSegment, Settlement } from '../types'

export function AdminMapPage() {
  const { id } = useParams()
  const [settlement, setSettlement] = useState<Settlement | null>(null)
  const [user, setUser] = useState<AuthUser | null>(null)
  const [roads, setRoads] = useState<RoadSegment[]>([])
  const [draft, setDraft] = useState<Coordinate[]>([])
  const [name, setName] = useState('Новый проезд')
  const [priority, setPriority] = useState<RoadPriority>('RESIDENTIAL')
  const [selectedRoadId, setSelectedRoadId] = useState<string | null>(null)
  const [winterActive, setWinterActive] = useState(true)
  const [notes, setNotes] = useState('')
  const [loading, setLoading] = useState(true)
  const [saving, setSaving] = useState(false)
  const [message, setMessage] = useState('')
  const [deleteOpen, setDeleteOpen] = useState(false)
  const [osmRadius, setOsmRadius] = useState(1500)
  const [osmPreview, setOsmPreview] = useState<OsmRoadPreview | null>(null)
  const [selectedOsmWays, setSelectedOsmWays] = useState<number[]>([])

  const load = async () => {
    if (!id) return
    const [settlementData, roadData, authUser] = await Promise.all([
      api<Settlement>(`/api/settlements/${id}`),
      api<RoadSegment[]>(`/api/settlements/${id}/road-segments`),
      api<AuthUser>('/api/auth/me'),
    ])
    setSettlement(settlementData); setRoads(roadData); setUser(authUser); setLoading(false)
  }
  useEffect(() => { void load() }, [id])

  const addPoint = (coordinate: Coordinate) => {
    setDraft(current => current.length >= 500 ? current : [...current, coordinate])
    setMessage('')
  }

  const resetEditor = () => {
    setSelectedRoadId(null); setDraft([]); setName('Новый проезд'); setPriority('RESIDENTIAL')
    setWinterActive(true); setNotes(''); setMessage('')
  }

  const selectRoad = (road: RoadSegment) => {
    setSelectedRoadId(road.id); setDraft(road.coordinates); setName(road.name); setPriority(road.priority)
    setWinterActive(road.winterActive); setNotes(road.notes || ''); setMessage('Сегмент открыт для редактирования.')
  }

  const save = async (event: FormEvent) => {
    event.preventDefault()
    if (!id || draft.length < 2) { setMessage('Поставьте на карте минимум две точки.'); return }
    setSaving(true)
    try {
      const editing = !!selectedRoadId
      const payload = { name, coordinates: draft, priority, winterActive, notes }
      if (selectedRoadId) await put(`/api/road-segments/${selectedRoadId}`, payload)
      else await post(`/api/settlements/${id}/road-segments`, payload)
      resetEditor(); setMessage(editing ? 'Изменения сегмента сохранены.' : 'Сегмент сохранён в зимней карте.')
      await load()
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось сохранить') }
    finally { setSaving(false) }
  }

  const deleteRoad = async () => {
    const road = roads.find(item => item.id === selectedRoadId)
    if (!road) return
    setSaving(true)
    try { await remove(`/api/road-segments/${road.id}`); setDeleteOpen(false); resetEditor(); setMessage('Сегмент удалён.'); await load() }
    catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось удалить сегмент') }
    finally { setSaving(false) }
  }

  const importGeoJson = async (file?: File) => {
    if (!id || !file) return
    setSaving(true); setMessage('')
    try {
      const payload = JSON.parse(await file.text())
      const imported = await post<RoadSegment[]>(`/api/settlements/${id}/road-segments/import/geojson`, payload)
      setMessage(`Импортировано сегментов: ${imported.length}. Проверьте приоритеты и названия.`)
      await load()
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось импортировать GeoJSON') }
    finally { setSaving(false) }
  }

  const previewOsm = async () => {
    if (!id) return
    setSaving(true); setMessage('')
    try {
      const preview = await post<OsmRoadPreview>(`/api/settlements/${id}/road-segments/import/osm/preview`, { radiusMeters: osmRadius })
      setOsmPreview(preview)
      setSelectedOsmWays(preview.candidates.map(candidate => candidate.osmWayId))
      setMessage(preview.candidates.length
        ? `Найдено дорог: ${preview.candidates.length}. Снимите лишние и подтвердите импорт.`
        : 'OSM не вернул подходящих автомобильных дорог в выбранном радиусе.')
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось получить дороги из OSM') }
    finally { setSaving(false) }
  }

  const importOsm = async () => {
    if (!id || !osmPreview) return
    const selected = osmPreview.candidates.filter(candidate => selectedOsmWays.includes(candidate.osmWayId))
    if (!selected.length) { setMessage('Выберите хотя бы одну дорогу для импорта.'); return }
    setSaving(true); setMessage('')
    try {
      const payload = {
        type: 'FeatureCollection',
        features: selected.map(candidate => ({
          type: 'Feature',
          properties: { name: candidate.name, osmWayId: candidate.osmWayId, highway: candidate.highway },
          geometry: { type: 'LineString', coordinates: candidate.coordinates.map(point => [point.lon, point.lat]) },
        })),
      }
      const imported = await post<RoadSegment[]>(`/api/settlements/${id}/road-segments/import/geojson`, payload)
      setOsmPreview(null); setSelectedOsmWays([])
      setMessage(`Импортировано дорог из OSM: ${imported.length}. Теперь проверьте приоритеты и исключите лишние участки.`)
      await load()
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось импортировать выбранные дороги') }
    finally { setSaving(false) }
  }

  const toggleOsmWay = (osmWayId: number) => {
    setSelectedOsmWays(current => current.includes(osmWayId)
      ? current.filter(value => value !== osmWayId)
      : [...current, osmWayId])
  }

  if (loading || !settlement) return <AppShell><Loading label="Открываем карту дорог" /></AppShell>
  const canManage = canManageSettlement(user, settlement)

  return <AppShell settlementName={settlement.name} settlementId={settlement.id}>
    <div className="page-head"><div><p className="eyebrow">Зимняя схема</p><h1>Карта дорог</h1><p>Создавайте сегменты и поддерживайте зимний контур в актуальном состоянии. Исторические статусы остаются внутри выездов.</p></div>
      {canManage && <div className="head-actions"><button className="button button-primary" disabled={saving} onClick={() => void previewOsm()}>Найти дороги OSM</button><label className="button button-ghost">Импорт GeoJSON<input type="file" accept=".json,.geojson,application/geo+json,application/json" hidden onChange={event => void importGeoJson(event.target.files?.[0])} /></label><button className="button button-ghost" onClick={resetEditor}>Новый сегмент</button><button className="button button-ghost" onClick={() => setDraft([])}>Перерисовать точки</button></div>}</div>
    <div className="map-editor-grid">
      <section className="panel map-panel">
        <MapView roads={roads} center={[settlement.mapCenterLat, settlement.mapCenterLon]} zoom={settlement.mapZoom} draft={canManage ? draft : []} onMapClick={canManage ? addPoint : undefined}
          onRoadClick={selectRoad} selectedRoadId={selectedRoadId || undefined} height="calc(100vh - 210px)" />
      </section>
      <aside className="panel road-editor">
        <p className="eyebrow">{canManage ? 'Редактор сегмента' : 'Просмотр сегмента'}</p><h2>{selectedRoadId ? name : canManage && draft.length ? `${draft.length} точек` : 'Карта дорог'}</h2>
        <p className="muted">{canManage ? 'Выберите найденные дороги OSM, импортируйте GeoJSON или проведите линию вручную. Перед первым выездом проверьте приоритеты и исключите чужие дороги.' : 'Режим только для чтения. Геометрию и приоритеты может менять администратор посёлка или организации.'}</p>
        {canManage && <section className="osm-import-card">
          <div className="osm-import-controls"><label>Радиус поиска, м<input type="number" min="100" max="10000" step="100" value={osmRadius} onChange={event => setOsmRadius(Number(event.target.value))} /></label>
            <button type="button" className="button button-secondary" disabled={saving} onClick={() => void previewOsm()}>{saving ? 'Получаем…' : 'Предпросмотр OSM'}</button></div>
          {osmPreview && <><div className="osm-import-summary"><strong>{selectedOsmWays.length} из {osmPreview.candidateCount}</strong><span>{osmPreview.truncated ? 'Список ограничен серверным лимитом.' : 'Выберите только дороги вашей территории.'}</span></div>
            <div className="osm-road-list">{osmPreview.candidates.map(candidate => <label key={candidate.osmWayId}><input type="checkbox" checked={selectedOsmWays.includes(candidate.osmWayId)} onChange={() => toggleOsmWay(candidate.osmWayId)} />
              <span><strong>{candidate.name}</strong><small>{candidate.highway} · {Math.round(candidate.lengthMeters)} м</small></span></label>)}</div>
            <div className="form-actions"><button type="button" className="button button-primary" disabled={saving || !selectedOsmWays.length} onClick={() => void importOsm()}>Импортировать выбранные</button>
              <button type="button" className="button button-ghost" onClick={() => { setOsmPreview(null); setSelectedOsmWays([]) }}>Отменить</button></div></>}
        </section>}
        {canManage && <form onSubmit={save}>
          <label>Название<input value={name} onChange={event => setName(event.target.value)} required /></label>
          <label>Приоритет<select value={priority} onChange={event => setPriority(event.target.value as RoadPriority)}>
            {(['CRITICAL', 'MAIN', 'RESIDENTIAL', 'SECONDARY', 'ON_DEMAND', 'DO_NOT_CLEAN'] as RoadPriority[]).map(value => <option key={value} value={value}>{statusLabel[value]}</option>)}
          </select></label>
          <label className="check-field"><input type="checkbox" checked={winterActive} onChange={event => setWinterActive(event.target.checked)} /><span>Убирать зимой</span></label>
          <label>Примечание<textarea rows={3} value={notes} onChange={event => setNotes(event.target.value)} /></label>
          {message && <div className={message.includes('сохран') || message.includes('удалён') ? 'alert alert-success' : 'alert'}>{message}</div>}
          <button className="button button-primary button-large" disabled={saving || draft.length < 2}>{saving ? 'Сохраняем…' : selectedRoadId ? 'Сохранить изменения' : 'Сохранить дорогу'}</button>
          {selectedRoadId && <button type="button" className="button button-ghost danger-button" disabled={saving} onClick={() => setDeleteOpen(true)}>Удалить ошибочный сегмент</button>}
        </form>}
        <div className="road-list-mini"><h3>Сегменты · {roads.length}</h3>{roads.map(road => <button type="button" className={selectedRoadId === road.id ? 'selected' : ''} onClick={() => selectRoad(road)} key={road.id}>
          <i className={`priority-dot priority-${road.priority.toLowerCase()}`} /><span>{road.name}<small>{statusLabel[road.priority]} · {Math.round(road.lengthMeters)} м</small></span></button>)}</div>
      </aside>
    </div>
    <DecisionDialog open={deleteOpen} title={`Удалить сегмент «${roads.find(item => item.id === selectedRoadId)?.name || ''}»?`} description="Удаление разрешено только для ошибочно созданного сегмента, который ещё не закреплён в истории выездов. Сервер отклонит удаление используемой дороги." confirmLabel="Удалить сегмент" danger busy={saving} onCancel={() => setDeleteOpen(false)} onConfirm={deleteRoad} />
  </AppShell>
}
