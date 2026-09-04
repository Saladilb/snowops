import { useState } from 'react'
import { formatDate } from '../../format'
import type { Report } from '../../types'
import { StatusPill } from '../StatusPill'

export function ReportLifecyclePanel({ history, canManage, disabled, onCorrect, onRevoke, timezone }: {
  history: Report[]
  canManage: boolean
  disabled: boolean
  onCorrect: (body: { reason: string; adminComment?: string; publicComment?: string }) => Promise<boolean>
  onRevoke: (reason: string) => Promise<boolean>
  timezone: string
}) {
  const publicHistory = history.filter(item => item.type === 'PUBLIC')
  const current = publicHistory.find(item => item.status === 'PUBLISHED')
  const [reason, setReason] = useState('')
  const [adminComment, setAdminComment] = useState('')
  const [publicComment, setPublicComment] = useState('')
  const [revokeReason, setRevokeReason] = useState('')

  return <section className="panel report-history"><div className="panel-head"><div><p className="eyebrow">Версии отчёта</p><h2>Неизменяемая история публикаций</h2></div><span>{publicHistory.length} версий</span></div>
    <div className="table-wrap"><table><thead><tr><th>Версия</th><th>Статус</th><th>Опубликована</th><th>Причина</th><th>SHA-256</th></tr></thead><tbody>
      {publicHistory.map(report => <tr key={report.id}><td>v{report.revision}</td><td><StatusPill status={report.status} /></td>
        <td>{formatDate(report.publishedAt || report.generatedAt, timezone)}</td><td>{report.correctionReason || 'Первичная публикация'}</td>
        <td><code className="compact-hash">{report.snapshotSha256 || 'нет подписанного снимка'}</code></td></tr>)}
    </tbody></table></div>
    {canManage && current && <div className="report-lifecycle-actions">
      <details><summary>Создать исправляющую версию</summary><form onSubmit={event => { event.preventDefault(); void onCorrect({ reason: reason.trim(), adminComment: adminComment.trim() || undefined, publicComment: publicComment.trim() || undefined }).then(success => { if (success) { setReason(''); setAdminComment(''); setPublicComment('') } }) }}>
        <label>Причина исправления<textarea required maxLength={2000} rows={2} value={reason} onChange={event => setReason(event.target.value)} /></label>
        <label>Внутренний комментарий<textarea maxLength={2000} rows={2} value={adminComment} onChange={event => setAdminComment(event.target.value)} /></label>
        <label>Комментарий жителям<textarea maxLength={2000} rows={2} value={publicComment} onChange={event => setPublicComment(event.target.value)} /></label>
        <button className="button button-primary" disabled={disabled || !reason.trim()}>Опубликовать новую версию</button>
      </form></details>
      <details><summary>Отозвать текущий отчёт</summary><form onSubmit={event => { event.preventDefault(); void onRevoke(revokeReason.trim()).then(success => { if (success) setRevokeReason('') }) }}>
        <label>Причина отзыва<textarea required maxLength={2000} rows={2} value={revokeReason} onChange={event => setRevokeReason(event.target.value)} /></label>
        <button className="button button-ghost danger-button" disabled={disabled || !revokeReason.trim()}>Отозвать отчёт</button>
      </form></details>
    </div>}
  </section>
}
