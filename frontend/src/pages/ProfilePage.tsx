import { type FormEvent, useState } from 'react'
import { post } from '../api'
import { AppShell } from '../components/AppShell'

export function ProfilePage() {
  const [currentPassword, setCurrentPassword] = useState('')
  const [newPassword, setNewPassword] = useState('')
  const [confirmation, setConfirmation] = useState('')
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    if (newPassword !== confirmation) {
      setMessage('Новый пароль и подтверждение не совпадают.')
      return
    }
    setBusy(true)
    setMessage('')
    try {
      await post<void>('/api/auth/password', { currentPassword, newPassword })
      setCurrentPassword(''); setNewPassword(''); setConfirmation('')
      setMessage('Пароль изменён.')
    } catch (error) {
      setMessage(error instanceof Error ? error.message : 'Не удалось изменить пароль')
    } finally {
      setBusy(false)
    }
  }

  return <AppShell>
    <div className="page-head"><div><p className="eyebrow">Учётная запись</p><h1>Безопасность</h1><p>Смените пароль своей учётной записи.</p></div></div>
    <form className="panel compact-form" onSubmit={submit}>
      <div className="review-grid">
        <label>Текущий пароль<input required type="password" value={currentPassword} onChange={event => setCurrentPassword(event.target.value)} /></label>
        <label>Новый пароль<input required minLength={12} type="password" value={newPassword} onChange={event => setNewPassword(event.target.value)} /></label>
        <label>Повторите новый пароль<input required minLength={12} type="password" value={confirmation} onChange={event => setConfirmation(event.target.value)} /></label>
      </div>
      {message && <div className={message === 'Пароль изменён.' ? 'alert alert-success' : 'alert alert-error'} role="status">{message}</div>}
      <button className="button button-primary" disabled={busy}>{busy ? 'Сохраняем…' : 'Сменить пароль'}</button>
    </form>
  </AppShell>
}
