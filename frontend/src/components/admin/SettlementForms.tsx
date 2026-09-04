import { type FormEvent, useState } from 'react'
import { post, put } from '../../api'
import { MapView } from '../MapView'
import type { Coordinate, PublicVisibilityProfile, ResidentIssueIntakeMode, Settlement } from '../../types'

export function SettlementForm({ onCreated }: { onCreated: (settlement: Settlement) => void }) {
  const [name, setName] = useState('Новый посёлок')
  const [addressText, setAddressText] = useState('')
  const [region, setRegion] = useState('Республика Татарстан')
  const [district, setDistrict] = useState('')
  const [lat, setLat] = useState(55.8)
  const [lon, setLon] = useState(49.1)
  const [zoom, setZoom] = useState(15)
  const [homesCount, setHomesCount] = useState(100)
  const [gpsRetentionDays, setGpsRetentionDays] = useState(180)
  const [reportRetentionDays, setReportRetentionDays] = useState(1095)
  const [evidenceRetentionHours, setEvidenceRetentionHours] = useState(72)
  const [locationMessage, setLocationMessage] = useState('Нажмите на карту примерно в центре территории.')
  const slugify = (value: string) => value.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || `settlement-${Date.now()}`
  const [slug, setSlug] = useState(`settlement-${Date.now()}`)

  const setCenter = (coordinate: Coordinate) => {
    setLat(Number(coordinate.lat.toFixed(6))); setLon(Number(coordinate.lon.toFixed(6)))
    setLocationMessage('Центр территории отмечен. Точную границу и дороги вы проверите следующим шагом.')
  }

  const useCurrentLocation = () => {
    if (!navigator.geolocation) { setLocationMessage('Браузер не поддерживает определение местоположения. Отметьте центр на карте.'); return }
    setLocationMessage('Определяем местоположение…')
    navigator.geolocation.getCurrentPosition(
      position => setCenter({ lat: position.coords.latitude, lon: position.coords.longitude }),
      () => setLocationMessage('Не удалось получить геопозицию. Отметьте центр территории на карте.'),
      { enableHighAccuracy: true, timeout: 10000, maximumAge: 60000 },
    )
  }

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    onCreated(await post<Settlement>('/api/settlements', {
      name, addressText, region, cityOrDistrict: district, timezone: 'Europe/Moscow',
      mapCenterLat: lat, mapCenterLon: lon, mapZoom: zoom, publicSlug: slug, publicEnabled: true,
      productMode: 'FIRST_SNOWFALL', publicVisibilityProfile: 'STATUS_ONLY', publicCompactDefault: true, residentIssueIntakeMode: 'PUBLISHED_ONLY', residentIssuePhotoEnabled: true, homesCount, gpsRetentionDays, reportRetentionDays, evidenceRetentionHours,
    }))
  }

  return <form className="panel settlement-form settlement-quick-form" onSubmit={submit}>
    <div><p className="eyebrow">Новый зимний контур</p><h2>Подключить территорию</h2><p>Для первого снегопада достаточно названия и примерного центра. Дороги SnowOps предложит на следующем шаге.</p></div>
    <div className="settlement-quick-grid">
      <div className="settings-grid settlement-main-fields">
        <label>Название<input value={name} onChange={event => { setName(event.target.value); setSlug(slugify(event.target.value)) }} required /></label>
        <label>Количество домов<input type="number" min="1" value={homesCount} onChange={event => setHomesCount(Number(event.target.value))} /></label>
        <label className="field-wide">Адрес или ориентир<input value={addressText} onChange={event => setAddressText(event.target.value)} placeholder="Например, КП Лесной берег, Зеленодольский район" /></label>
        <label>Регион<input value={region} onChange={event => setRegion(event.target.value)} /></label>
        <label>Район / город<input value={district} onChange={event => setDistrict(event.target.value)} /></label>
      </div>
      <div className="settlement-location-picker">
        <MapView roads={[]} center={[lat, lon]} zoom={zoom} draft={[{ lat, lon }]} onMapClick={setCenter} height={280} />
        <div className="settlement-location-actions"><p>{locationMessage}</p><button type="button" className="button button-secondary" onClick={useCurrentLocation}>Моё местоположение</button></div>
      </div>
    </div>
    <details className="settlement-create-advanced"><summary>Дополнительные параметры</summary>
      <div className="settings-grid">
        <label>Публичный адрес<input value={slug} onChange={event => setSlug(event.target.value.toLowerCase())} pattern="[a-z0-9]+(?:-[a-z0-9]+)*" required /></label>
        <label>Масштаб карты<input type="number" min="1" max="20" value={zoom} onChange={event => setZoom(Number(event.target.value))} /></label>
        <label>Широта центра<input type="number" step="0.000001" min="-90" max="90" value={lat} onChange={event => setLat(Number(event.target.value))} /></label>
        <label>Долгота центра<input type="number" step="0.000001" min="-180" max="180" value={lon} onChange={event => setLon(Number(event.target.value))} /></label>
        <label>GPS, дней<input type="number" min="1" max="3650" value={gpsRetentionDays} onChange={event => setGpsRetentionDays(Number(event.target.value))} /></label>
        <label>Публичная история, дней<input type="number" min="30" max="3650" value={reportRetentionDays} onChange={event => setReportRetentionDays(Number(event.target.value))} /></label>
        <label>Медиа, часов<input type="number" min="1" max="720" value={evidenceRetentionHours} onChange={event => setEvidenceRetentionHours(Number(event.target.value))} /></label>
      </div>
    </details>
    <button className="button button-primary button-large">Создать и перейти к первому снегопаду</button>
  </form>
}

export function SettlementSettings({ settlement, onSaved }: { settlement: Settlement; onSaved: (settlement: Settlement) => void }) {
  const [name, setName] = useState(settlement.name)
  const [addressText, setAddressText] = useState(settlement.addressText || '')
  const [region, setRegion] = useState(settlement.region || '')
  const [district, setDistrict] = useState(settlement.cityOrDistrict || '')
  const [lat, setLat] = useState(settlement.mapCenterLat)
  const [lon, setLon] = useState(settlement.mapCenterLon)
  const [zoom, setZoom] = useState(settlement.mapZoom)
  const [slug, setSlug] = useState(settlement.publicSlug)
  const [publicEnabled, setPublicEnabled] = useState(settlement.publicEnabled)
  const [productMode, setProductMode] = useState(settlement.productMode)
  const [publicVisibilityProfile, setPublicVisibilityProfile] = useState<PublicVisibilityProfile>(settlement.publicVisibilityProfile || 'STATUS_ONLY')
  const [publicCompactDefault, setPublicCompactDefault] = useState(settlement.publicCompactDefault ?? true)
  const [residentIssueIntakeMode, setResidentIssueIntakeMode] = useState<ResidentIssueIntakeMode>(settlement.residentIssueIntakeMode || 'PUBLISHED_ONLY')
  const [residentIssuePhotoEnabled, setResidentIssuePhotoEnabled] = useState(settlement.residentIssuePhotoEnabled ?? true)
  const [homesCount, setHomesCount] = useState(settlement.homesCount || 1)
  const [gpsRetentionDays, setGpsRetentionDays] = useState(settlement.gpsRetentionDays || 180)
  const [reportRetentionDays, setReportRetentionDays] = useState(settlement.reportRetentionDays || 1095)
  const [evidenceRetentionHours, setEvidenceRetentionHours] = useState(settlement.evidenceRetentionHours || 72)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const submit = async (event: FormEvent) => {
    event.preventDefault(); setBusy(true); setMessage('')
    try {
      const result = await put<Settlement>(`/api/settlements/${settlement.id}`, {
        organizationId: settlement.organizationId, name, addressText, region, cityOrDistrict: district,
        timezone: settlement.timezone, mapCenterLat: lat, mapCenterLon: lon, mapZoom: zoom,
        publicSlug: slug, publicEnabled, productMode, publicVisibilityProfile, publicCompactDefault, residentIssueIntakeMode, residentIssuePhotoEnabled, homesCount, gpsRetentionDays, reportRetentionDays, evidenceRetentionHours,
        expectedVersion: settlement.version,
      })
      setMessage('Настройки сохранены.'); onSaved(result)
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось сохранить настройки') }
    finally { setBusy(false) }
  }
  return <form className="panel settlement-settings" onSubmit={submit}><div className="panel-head"><div><p className="eyebrow">Объект SnowOps</p><h2>Основные параметры</h2></div>
    <a href={`/p/${slug}`} target="_blank" rel="noreferrer">Открыть публичную страницу ↗</a></div>
    <div className="settings-grid"><label>Название<input value={name} onChange={event => setName(event.target.value)} required /></label>
      <label>Публичный адрес<input value={slug} onChange={event => setSlug(event.target.value.toLowerCase())} pattern="[a-z0-9]+(?:-[a-z0-9]+)*" required /></label>
      <label className="field-wide">Адрес<input value={addressText} onChange={event => setAddressText(event.target.value)} /></label>
      <label>Регион<input value={region} onChange={event => setRegion(event.target.value)} /></label><label>Район<input value={district} onChange={event => setDistrict(event.target.value)} /></label>
      <label>Широта центра<input type="number" step="0.000001" min="-90" max="90" value={lat} onChange={event => setLat(Number(event.target.value))} /></label>
      <label>Долгота центра<input type="number" step="0.000001" min="-180" max="180" value={lon} onChange={event => setLon(Number(event.target.value))} /></label>
      <label>Масштаб карты<input type="number" min="1" max="20" value={zoom} onChange={event => setZoom(Number(event.target.value))} /></label>
      <label>Домов<input type="number" min="1" value={homesCount} onChange={event => setHomesCount(Number(event.target.value))} /></label>
      <label>GPS, дней<input type="number" min="1" max="3650" value={gpsRetentionDays} onChange={event => setGpsRetentionDays(Number(event.target.value))} /></label>
      <label>Публичная история, дней<input type="number" min="30" max="3650" value={reportRetentionDays} onChange={event => setReportRetentionDays(Number(event.target.value))} /></label>
      <label>Медиа, часов<input type="number" min="1" max="720" value={evidenceRetentionHours} onChange={event => setEvidenceRetentionHours(Number(event.target.value))} /></label>
      <label>Режим продукта<select value={productMode} onChange={event => setProductMode(event.target.value as Settlement['productMode'])}>
        <option value="FIRST_SNOWFALL">Первый снегопад</option><option value="SETTLEMENT">Посёлок</option>
        <option value="MULTI_SITE">Несколько объектов</option><option value="MUNICIPAL">Муниципальный</option><option value="ADVANCED">Расширенный</option>
      </select></label>
      <label>Что показывать жителям<select value={publicVisibilityProfile} onChange={event => setPublicVisibilityProfile(event.target.value as PublicVisibilityProfile)}>
        <option value="STATUS_ONLY">Только статус улиц</option><option value="STATUS_EVIDENCE">Статус и проверенные фото</option>
        <option value="STATUS_FINANCE">Статус и общая стоимость</option><option value="FULL">Полная прозрачность</option>
      </select></label>
      <label>Обращения жителей<select value={residentIssueIntakeMode} onChange={event => setResidentIssueIntakeMode(event.target.value as ResidentIssueIntakeMode)}>
        <option value="DISABLED">Выключены</option><option value="PUBLISHED_ONLY">После опубликованной уборки</option><option value="ALWAYS">Доступны всегда</option>
      </select></label>
      <label className="check-field"><input type="checkbox" checked={residentIssuePhotoEnabled} onChange={event => setResidentIssuePhotoEnabled(event.target.checked)} /><span>Разрешить жителям прикладывать фотографии</span></label>
      <label className="check-field"><input type="checkbox" checked={publicCompactDefault} onChange={event => setPublicCompactDefault(event.target.checked)} /><span>Открывать короткий режим для жителей</span></label>
      <label className="check-field"><input type="checkbox" checked={publicEnabled} onChange={event => setPublicEnabled(event.target.checked)} /><span>Публичная страница включена</span></label></div>
    {message && <div className={message.includes('сохранены') ? 'alert alert-success' : 'alert alert-error'}>{message}</div>}
    <button className="button button-primary" disabled={busy}>{busy ? 'Сохраняем…' : 'Сохранить настройки'}</button>
  </form>
}
