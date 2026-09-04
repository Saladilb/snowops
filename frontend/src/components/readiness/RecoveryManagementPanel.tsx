import { useMemo, useState, type FormEvent } from 'react'
import { post, upload } from '../../api'
import { formatDate } from '../../format'
import type { RecoveryPackage } from '../../types'

export function RecoveryManagementPanel({ packages, busy, run }: {
  settlementId: string; packages: RecoveryPackage[]; busy: string
  run: (key: string, action: () => Promise<unknown>) => Promise<void>
}) {
  const [sessionId, setSessionId] = useState(''); const [file, setFile] = useState<File | null>(null)
  const [reason, setReason] = useState('Пакет проверен ответственным'); const [correctiveSessionId, setCorrectiveSessionId] = useState('')
  const packageSize = useMemo(() => packages.reduce((sum, item) => sum + item.payloadSizeBytes, 0), [packages])
  const submit = (event: FormEvent) => { event.preventDefault(); if (!file || !sessionId) return
    void run('recovery-upload', async () => { const body = new FormData(); body.append('file', file); await upload(`/api/work-sessions/${sessionId}/recovery-packages`, body); setFile(null) }) }
  return <section className="panel"><div className="panel-head"><div><p className="eyebrow">Recovery intake</p><h2>Карантин непринятых данных</h2></div><span>{packages.length} · {(packageSize / 1024 / 1024).toFixed(1)} МБ</span></div>
    <p className="muted">Пакет нужно разобрать до review deadline. Нерешённый пакет хранится до hard deadline, затем содержимое удаляется, а metadata и аудит остаются. Повторная загрузка ремонтирует удалённую или недоступную storage-ревизию.</p>
    <form className="form-grid compact-form" onSubmit={submit}><label>ID выезда<input value={sessionId} onChange={e => setSessionId(e.target.value)} required /></label>
      <label>Recovery bundle<input type="file" accept=".snowops-recovery,application/vnd.snowops.recovery,application/json,.json" onChange={e => setFile(e.target.files?.[0] || null)} required /></label>
      <button className="button button-primary" disabled={!!busy || !file}>Карантин / repair / re-import</button></form>
    <div className="form-grid compact-form"><label>Комментарий решения<input value={reason} onChange={e => setReason(e.target.value)} maxLength={2000} /></label>
      <label>Корректирующий выезд<input value={correctiveSessionId} onChange={e => setCorrectiveSessionId(e.target.value)} placeholder="UUID, необязательно" /></label></div>
    <div className="settings-list">{packages.map(item => <article className={`settings-card ${item.reviewOverdue ? 'recovery-overdue' : ''}`} key={item.id}><div><strong>Выезд {item.workSessionId}</strong>
      <p>GPS {item.gpsPointsCount} · медиа {item.mediaItemsCount} · ревизия {item.contentRevision} · repair {item.storageRepairCount}</p>
      <small>SHA {item.payloadSha256.slice(0, 16)}… · импорт {formatDate(item.importedAt)} · {item.provenance === 'DRIVER_SESSION_SIGNED' ? 'подписан секретом сессии, не аппаратная аттестация GPS' : 'непроверенный импорт'}</small>
      <small>Разобрать до {formatDate(item.reviewDueAt)} · предельное хранение до {formatDate(item.hardExpireAt)}</small>
      {item.reviewOverdue && item.status === 'QUARANTINED' && <small className="alert alert-warning">Срок разбора истёк. Примите решение до hard deadline.</small>}
      {item.lastStorageRepairAt && <small>Storage repaired {formatDate(item.lastStorageRepairAt)} пользователем {item.lastStorageRepairBy}</small>}
      {item.replacementPending && <small className="alert alert-info">{item.pendingReplacementKind === 'RESTORE' ? 'Восстановление' : 'Repair'} подготовлено {formatDate(item.replacementStartedAt)} пользователем {item.replacementStartedBy}. Текущая ревизия не переключится до подтверждённой финализации объекта.</small>}
      <small>{item.purgedAt ? 'Содержимое удалено; повторная загрузка создаст новую ревизию.' : item.legalHold ? 'Legal hold' : item.contentAvailable ? `Контент доступен до ${formatDate(item.contentExpiresAt)}` : 'Storage object недоступен; повторная загрузка выполнит repair.'}</small></div><div className="head-actions">
        {item.contentAvailable && <a className="button button-ghost" href={`/api/recovery-packages/${item.id}/content`}>Скачать</a>}
        {!item.purgedAt && <button className="button button-ghost" disabled={!!busy || !reason.trim()} onClick={() => void run(`recovery-hold-${item.id}`, () => post(`/api/recovery-packages/${item.id}/retention`, { legalHold: !item.legalHold, reason, expectedVersion: item.version }))}>{item.legalHold ? 'Снять legal hold' : 'Legal hold'}</button>}
        {item.status === 'QUARANTINED' && <><button className="button button-secondary" disabled={!!busy || !reason.trim()} onClick={() => void run(`recovery-accept-${item.id}`, () => post(`/api/recovery-packages/${item.id}/decision`, { status: 'ACCEPTED', correctiveSessionId: correctiveSessionId.trim() || null, reason, expectedVersion: item.version }))}>Принять</button>
          <button className="button button-danger" disabled={!!busy || !reason.trim()} onClick={() => void run(`recovery-reject-${item.id}`, () => post(`/api/recovery-packages/${item.id}/decision`, { status: 'REJECTED', correctiveSessionId: null, reason, expectedVersion: item.version }))}>Отклонить</button></>}
      </div></article>)}</div>
    {!packages.length && <div className="empty">Карантин пуст.</div>}
  </section>
}
