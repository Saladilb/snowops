import { type FormEvent, useEffect, useMemo, useState } from 'react'
import { api, patch, post } from '../api'
import { AppShell } from '../components/AppShell'
import { Loading } from '../components/Loading'
import { formatDate } from '../format'
import type { AdminUser, Contractor, Settlement, UserRole } from '../types'

const roles: UserRole[] = ['SYSTEM_ADMIN', 'ORG_ADMIN', 'SETTLEMENT_ADMIN', 'SETTLEMENT_VIEWER', 'CONTRACTOR']

export function UsersPage() {
  const [users, setUsers] = useState<AdminUser[]>([])
  const [settlements, setSettlements] = useState<Settlement[]>([])
  const [loading, setLoading] = useState(true)
  const [message, setMessage] = useState('')

  const load = async () => {
    const [userData, settlementData] = await Promise.all([
      api<AdminUser[]>('/api/admin/users'), api<Settlement[]>('/api/settlements'),
    ])
    setUsers(userData)
    setSettlements(settlementData)
    setLoading(false)
  }

  useEffect(() => {
    void load().catch(error => {
      setMessage(error instanceof Error ? error.message : 'Не удалось загрузить пользователей')
      setLoading(false)
    })
  }, [])

  if (loading) return <AppShell><Loading label="Загружаем пользователей" /></AppShell>

  return <AppShell>
    <div className="page-head">
      <div>
        <p className="eyebrow">Безопасность и доступы</p>
        <h1>Пользователи</h1>
        <p>Каждая роль назначается только одной области: организации, посёлку или подрядчику.</p>
      </div>
    </div>
    {message && <div className="alert" role="status">{message}</div>}
    <CreateUserForm onCreated={async () => { await load(); setMessage('Пользователь создан.') }} />
    <section className="panel">
      <div className="panel-head"><div><p className="eyebrow">Учётные записи</p><h2>Доступы SnowOps</h2></div><span>{users.length}</span></div>
      <div className="user-admin-list">
        {users.map(user => <UserCard key={user.id} user={user} settlements={settlements} onChanged={load} onMessage={setMessage} />)}
      </div>
    </section>
  </AppShell>
}

function CreateUserForm({ onCreated }: { onCreated: () => Promise<void> }) {
  const [username, setUsername] = useState('')
  const [displayName, setDisplayName] = useState('')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    setBusy(true)
    setError('')
    try {
      await post('/api/admin/users', { username, displayName: displayName || null, email: email || null, password })
      setUsername(''); setDisplayName(''); setEmail(''); setPassword('')
      await onCreated()
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'Не удалось создать пользователя')
    } finally {
      setBusy(false)
    }
  }

  return <form className="panel compact-form" onSubmit={submit}>
    <div className="panel-head"><div><p className="eyebrow">Новая учётная запись</p><h2>Создать пользователя</h2></div></div>
    <div className="review-grid">
      <label>Логин<input required minLength={3} value={username} onChange={event => setUsername(event.target.value)} /></label>
      <label>Имя<input value={displayName} onChange={event => setDisplayName(event.target.value)} /></label>
      <label>Email<input type="email" value={email} onChange={event => setEmail(event.target.value)} /></label>
      <label>Пароль<input required minLength={12} type="password" value={password} onChange={event => setPassword(event.target.value)} /></label>
    </div>
    {error && <div className="alert alert-error" role="alert">{error}</div>}
    <button className="button button-primary" disabled={busy}>{busy ? 'Создаём…' : 'Создать'}</button>
  </form>
}

function UserCard({ user, settlements, onChanged, onMessage }: {
  user: AdminUser
  settlements: Settlement[]
  onChanged: () => Promise<void>
  onMessage: (value: string) => void
}) {
  const [role, setRole] = useState<UserRole>('SETTLEMENT_VIEWER')
  const [settlementId, setSettlementId] = useState('')
  const [contractors, setContractors] = useState<Contractor[]>([])
  const [contractorId, setContractorId] = useState('')
  const [password, setPassword] = useState('')
  const [busy, setBusy] = useState(false)
  const settlement = useMemo(() => settlements.find(item => item.id === settlementId), [settlements, settlementId])

  useEffect(() => {
    setContractorId('')
    if (!settlementId || role !== 'CONTRACTOR') {
      setContractors([])
      return
    }
    void api<Contractor[]>(`/api/settlements/${settlementId}/contractors`)
      .then(setContractors)
      .catch(() => setContractors([]))
  }, [settlementId, role])

  const perform = async (action: () => Promise<void>, success: string) => {
    setBusy(true)
    try {
      await action()
      await onChanged()
      onMessage(success)
    } catch (error) {
      onMessage(error instanceof Error ? error.message : 'Операция не выполнена')
    } finally {
      setBusy(false)
    }
  }

  const addMembership = async () => {
    if ((role === 'SETTLEMENT_ADMIN' || role === 'SETTLEMENT_VIEWER' || role === 'ORG_ADMIN') && !settlement) {
      onMessage('Выберите посёлок, чтобы определить область роли.')
      return
    }
    if (role === 'CONTRACTOR' && !contractorId) {
      onMessage('Выберите конкретного подрядчика.')
      return
    }
    await perform(async () => {
      await post(`/api/admin/users/${user.id}/memberships`, {
        role,
        contractorId: role === 'CONTRACTOR' ? contractorId : null,
        settlementId: role === 'SETTLEMENT_ADMIN' || role === 'SETTLEMENT_VIEWER' ? settlement?.id : null,
        organizationId: role === 'ORG_ADMIN' ? settlement?.organizationId : null,
      })
    }, 'Роль назначена.')
  }

  return <article className="user-admin-card">
    <div><b>{user.displayName || user.username}</b><small>{user.username} · {user.email || 'email не указан'} · {formatDate(user.createdAt)}</small></div>
    <div className="user-memberships">
      {user.memberships.length === 0 && <small>Ролей пока нет.</small>}
      {user.memberships.map(item => <span className={`viz-badge ${item.active ? '' : 'muted'}`} key={item.id}>
        {item.role}{item.active ? '' : ' · выключена'}
        <button type="button" disabled={busy} aria-label={item.active ? 'Деактивировать роль' : 'Активировать роль'}
          onClick={() => void perform(async () => { await patch(`/api/admin/users/${user.id}/memberships/${item.id}/active`, { active: !item.active }) }, item.active ? 'Роль отключена.' : 'Роль активирована.')}>{item.active ? '×' : '↻'}</button>
      </span>)}
    </div>
    <div className="user-admin-actions">
      {role !== 'SYSTEM_ADMIN' && <select value={settlementId} onChange={event => setSettlementId(event.target.value)}>
        <option value="">Выберите посёлок</option>
        {settlements.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
      </select>}
      <select value={role} onChange={event => setRole(event.target.value as UserRole)}>{roles.map(item => <option key={item} value={item}>{item}</option>)}</select>
      {role === 'CONTRACTOR' && <select value={contractorId} onChange={event => setContractorId(event.target.value)}>
        <option value="">Выберите подрядчика</option>
        {contractors.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
      </select>}
      <button type="button" className="button button-secondary" disabled={busy} onClick={() => void addMembership()}>Добавить роль</button>
    </div>
    <div className="user-admin-actions">
      <input type="password" minLength={12} placeholder="Новый пароль" value={password} onChange={event => setPassword(event.target.value)} />
      <button type="button" className="button button-ghost" disabled={busy || password.length < 12}
        onClick={() => void perform(async () => { await patch(`/api/admin/users/${user.id}/password`, { password }); setPassword('') }, 'Пароль изменён.')}>Сменить пароль</button>
      <button type="button" className="button button-ghost" disabled={busy}
        onClick={() => void perform(async () => { await patch(`/api/admin/users/${user.id}/active`, { active: !user.active }) }, user.active ? 'Пользователь деактивирован.' : 'Пользователь активирован.')}>{user.active ? 'Деактивировать' : 'Активировать'}</button>
    </div>
  </article>
}
