import { type FormEvent, useState } from 'react'
import { useLocation, useNavigate } from 'react-router-dom'
import { post } from '../api'
import type { AuthUser } from '../types'

export function LoginPage() {
  const navigate = useNavigate()
  const location = useLocation()
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    setBusy(true)
    setError('')
    try {
      const user = await post<AuthUser>('/api/auth/login', { username, password })
      const requested = (location.state as { from?: string } | null)?.from
      const adminRoles = ['SYSTEM_ADMIN', 'ORG_ADMIN', 'SETTLEMENT_ADMIN', 'SETTLEMENT_VIEWER']
      const contractorOnly = user.roles.includes('CONTRACTOR') && !user.roles.some(role => adminRoles.includes(role))
      navigate(requested || (contractorOnly ? '/contractor' : '/admin/settlements'), { replace: true })
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Не удалось войти')
    } finally {
      setBusy(false)
    }
  }

  return <main className="login-page">
    <section className="login-story">
      <div className="login-brand"><span className="brand-mark">S</span><b>SnowOps</b></div>
      <div>
        <p className="eyebrow">Зимняя операционка дорог</p>
        <h1>Почему выехали.<br />Где работали.<br /><em>Сколько стоило.</em></h1>
        <p>Единая доказательная история уборки для жителей, правления и подрядчика.</p>
      </div>
      <div className="login-chain"><span>Снегопад</span><i>→</i><span>GPS-факт</span><i>→</i><span>Отчёт</span></div>
    </section>
    <section className="login-panel">
      <form onSubmit={submit}>
        <p className="eyebrow">Административный доступ</p>
        <h2>Войти в SnowOps</h2>
        <p className="muted">Используйте учётную запись, выданную администратором проекта.</p>
        <label>Логин<input value={username} onChange={event => setUsername(event.target.value)} autoComplete="username" /></label>
        <label>Пароль<input type="password" value={password} onChange={event => setPassword(event.target.value)} autoComplete="current-password" /></label>
        {error && <div className="alert alert-error">{error}</div>}
        <button className="button button-primary button-large" disabled={busy}>{busy ? 'Входим…' : 'Войти'}</button>
        <small>GPS водителя и публичная страница открываются без административного логина.</small>
      </form>
    </section>
  </main>
}

