import { type FormEvent, useState } from 'react'
import { post } from '../../api'
import { formatMoney, statusLabel } from '../../format'
import type { Contractor, Vehicle } from '../../types'

export function ResourceManager({ settlementId, contractors, vehicles, onChanged }: {
  settlementId: string; contractors: Contractor[]; vehicles: Vehicle[]; onChanged: () => Promise<void>
}) {
  const [contractorName, setContractorName] = useState('')
  const [contactName, setContactName] = useState('')
  const [phone, setPhone] = useState('')
  const [rate, setRate] = useState(3000)
  const [minMinutes, setMinMinutes] = useState(120)
  const [vehicleName, setVehicleName] = useState('')
  const [vehicleType, setVehicleType] = useState('TRACTOR')
  const [plateNumber, setPlateNumber] = useState('')
  const [contractorId, setContractorId] = useState(contractors[0]?.id || '')
  const [busy, setBusy] = useState('')
  const [message, setMessage] = useState('')

  const createContractor = async (event: FormEvent) => {
    event.preventDefault(); setBusy('contractor'); setMessage('')
    try {
      await post(`/api/settlements/${settlementId}/contractors`, {
        name: contractorName, contactName: contactName || null, phone: phone || null, notes: null,
        defaultHourlyRateRub: rate, minBillableMinutes: minMinutes,
      })
      setContractorName(''); setContactName(''); setPhone(''); setMessage('Подрядчик добавлен.'); await onChanged()
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось добавить подрядчика') }
    finally { setBusy('') }
  }
  const createVehicle = async (event: FormEvent) => {
    event.preventDefault(); setBusy('vehicle'); setMessage('')
    try {
      await post(`/api/settlements/${settlementId}/vehicles`, {
        contractorId: contractorId || contractors[0]?.id || null, name: vehicleName, type: vehicleType,
        plateNumber: plateNumber || null, gpsSourceType: 'PHONE_WEB', notes: null,
      })
      setVehicleName(''); setPlateNumber(''); setMessage('Техника добавлена.'); await onChanged()
    } catch (caught) { setMessage(caught instanceof Error ? caught.message : 'Не удалось добавить технику') }
    finally { setBusy('') }
  }

  return <>
    {message && <div className={message.includes('добавлен') ? 'alert alert-success' : 'alert alert-error'}>{message}</div>}
    <div className="resource-layout">
      <form className="panel resource-form" onSubmit={createContractor}><p className="eyebrow">Исполнитель</p><h2>Новый подрядчик</h2>
        <label>Название<input value={contractorName} onChange={event => setContractorName(event.target.value)} placeholder="ИП Снегов" required /></label>
        <label>Контактное лицо<input value={contactName} onChange={event => setContactName(event.target.value)} /></label>
        <label>Телефон<input value={phone} onChange={event => setPhone(event.target.value)} /></label>
        <div className="form-row"><label>Ставка, ₽/час<input type="number" min="0" value={rate} onChange={event => setRate(Number(event.target.value))} /></label>
          <label>Минимум, мин<input type="number" min="0" value={minMinutes} onChange={event => setMinMinutes(Number(event.target.value))} /></label></div>
        <button className="button button-primary" disabled={!!busy}>{busy === 'contractor' ? 'Сохраняем…' : 'Добавить подрядчика'}</button>
      </form>
      <form className="panel resource-form" onSubmit={createVehicle}><p className="eyebrow">Единица техники</p><h2>Новая техника</h2>
        <label>Название<input value={vehicleName} onChange={event => setVehicleName(event.target.value)} placeholder="Трактор МТЗ-82" required /></label>
        <label>Тип<select value={vehicleType} onChange={event => setVehicleType(event.target.value)}>{['TRACTOR', 'LOADER', 'TRUCK', 'GRADER', 'OTHER'].map(value => <option key={value} value={value}>{statusLabel[value] || value}</option>)}</select></label>
        <label>Госномер<input value={plateNumber} onChange={event => setPlateNumber(event.target.value)} /></label>
        <label>Подрядчик<select value={contractorId} onChange={event => setContractorId(event.target.value)}><option value="">Без подрядчика</option>{contractors.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}</select></label>
        <button className="button button-primary" disabled={!!busy}>{busy === 'vehicle' ? 'Сохраняем…' : 'Добавить технику'}</button>
      </form>
    </div>
    <section className="panel resource-list"><div className="panel-head"><div><p className="eyebrow">Настроено</p><h2>Исполнители и машины</h2></div><span>{contractors.length} · {vehicles.length}</span></div>
      <div className="resource-cards">{contractors.map(contractor => <article key={contractor.id}><small>Подрядчик</small><b>{contractor.name}</b><span>{formatMoney(contractor.defaultHourlyRateRub)} / час · минимум {contractor.minBillableMinutes} мин</span></article>)}
        {vehicles.map(vehicle => <article key={vehicle.id}><small>{statusLabel[vehicle.type] || vehicle.type}</small><b>{vehicle.name}</b><span>{vehicle.plateNumber || 'номер не указан'} · GPS через телефон</span></article>)}</div>
    </section>
  </>
}
