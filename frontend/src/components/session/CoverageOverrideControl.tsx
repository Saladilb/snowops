import { useEffect, useState } from 'react'
import { statusLabel } from '../../format'
import type { Coverage, CoverageStatus } from '../../types'

export function CoverageOverrideControl({ item, disabled, onSave }: {
  item: Coverage
  disabled: boolean
  onSave: (status: CoverageStatus, notes: string) => Promise<void>
}) {
  const [status, setStatus] = useState<CoverageStatus>(item.status)
  const [notes, setNotes] = useState(item.notes || '')
  useEffect(() => { setStatus(item.status); setNotes(item.notes || '') }, [item.status, item.notes])

  return <details className="coverage-override"><summary>Изменить</summary><div>
    <select value={status} onChange={event => setStatus(event.target.value as CoverageStatus)}>
      {(['NOT_COVERED', 'PARTIALLY_COVERED', 'COVERED', 'DISPUTED', 'UNREACHABLE', 'IGNORED'] as CoverageStatus[]).map(value => <option value={value} key={value}>{statusLabel[value]}</option>)}
    </select>
    <input value={notes} onChange={event => setNotes(event.target.value)} placeholder="Причина корректировки" />
    <button type="button" className="button button-secondary" disabled={disabled || (status === item.status && notes === (item.notes || ''))} onClick={() => onSave(status, notes)}>Сохранить</button>
  </div></details>
}
