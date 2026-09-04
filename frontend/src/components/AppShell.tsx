import { NavLink, useNavigate, useParams } from 'react-router-dom'
import { api, post } from '../api'
import { useEffect, useState, type ReactNode } from 'react'
import type { AuthUser, Settlement } from '../types'
import { canManageSettlement } from '../permissions'

export function AppShell({ children, settlementName, settlementId }: { children: ReactNode; settlementName?: string; settlementId?: string }) {
  const { id } = useParams()
  const navigate = useNavigate()
  const currentSettlementId = settlementId || id
  const [user, setUser] = useState<AuthUser | null>(null)
  const [currentSettlement, setCurrentSettlement] = useState<Settlement | null>(null)

  useEffect(() => { void api<AuthUser>('/api/auth/me').then(setUser).catch(() => setUser(null)) }, [])
  useEffect(() => {
    if (!currentSettlementId) { setCurrentSettlement(null); return }
    void api<Settlement>(`/api/settlements/${currentSettlementId}`).then(setCurrentSettlement).catch(() => setCurrentSettlement(null))
  }, [currentSettlementId])

  const systemAdmin = user?.roles.includes('SYSTEM_ADMIN') ?? false
  const fullProduct = import.meta.env.VITE_PRODUCT_MODE === 'FULL'
  const adminRoles = ['SYSTEM_ADMIN', 'ORG_ADMIN', 'SETTLEMENT_ADMIN', 'SETTLEMENT_VIEWER']
  const contractorOnly = !!user?.roles.includes('CONTRACTOR') && !user.roles.some(role => adminRoles.includes(role))
  const root = currentSettlementId ? `/admin/settlements/${currentSettlementId}` : '/admin/settlements'
  const productMode = currentSettlement?.productMode || 'SETTLEMENT'
  const advancedMode = fullProduct || ['MULTI_SITE', 'MUNICIPAL', 'ADVANCED'].includes(productMode)
  const canManage = !!user && !!currentSettlement && canManageSettlement(user, currentSettlement)
  const productLabel = productMode === 'FIRST_SNOWFALL' ? 'первый снегопад' : advancedMode ? 'расширенный контур' : 'контроль уборки'

  const logout = async () => {
    await post<void>('/api/auth/logout')
    navigate('/login')
  }

  return <div className="app-shell">
    <aside className="sidebar">
      <NavLink to={contractorOnly ? '/contractor' : '/admin/settlements'} className="brand" aria-label="SnowOps">
        <span className="brand-mark">S</span>
        <span><b>SnowOps</b><small>{productLabel}</small></span>
      </NavLink>
      <div className="settlement-switcher">
        <small>Текущая территория</small>
        <strong>{settlementName || currentSettlement?.name || 'Выберите объект'}</strong>
      </div>
      <nav>
        {contractorOnly ? <NavLink to="/contractor"><span>↗</span> Мои выезды</NavLink> : <>
          <NavLink to={root} end><span>⌂</span> Обзор</NavLink>
          {currentSettlementId && <>
            {canManage && <NavLink to={`${root}/first-snowfall`}><span>❄</span> Первый снегопад</NavLink>}
            <NavLink to={`${root}/map`}><span>⌁</span> Карта дорог</NavLink>
            <NavLink to={`${root}/work-sessions`}><span>↗</span> Выезды</NavLink>
            <NavLink to={`${root}/issues`}><span>!</span> Обращения жителей</NavLink>
            {currentSettlement?.publicSlug && <a href={`/p/${currentSettlement.publicSlug}`} target="_blank" rel="noreferrer"><span>◎</span> Для жителей</a>}
            {advancedMode ? <>
              <NavLink to={`${root}/resources`}><span>⚙</span> Техника</NavLink>
              {fullProduct && <NavLink to={`${root}/operations`}><span>▦</span> Операции</NavLink>}
              <NavLink to={`${root}/weather`}><span>☁</span> Погода</NavLink>
              <NavLink to={`${root}/readiness`}><span>✓</span> Готовность</NavLink>
            </> : <details className="sidebar-advanced">
              <summary>Расширенные настройки</summary>
              <NavLink to={`${root}/resources`}><span>⚙</span> Подрядчики и техника</NavLink>
              <NavLink to={`${root}/weather`}><span>☁</span> Погодные основания</NavLink>
              <NavLink to={`${root}/readiness`}><span>✓</span> Техническая готовность</NavLink>
            </details>}
            <NavLink to={`${root}/settings`}><span>◌</span> Настройки</NavLink>
          </>}
          {systemAdmin && <NavLink to="/admin/users"><span>♙</span> Пользователи</NavLink>}
        </>}
        <NavLink to="/admin/profile"><span>⌁</span> Безопасность</NavLink>
      </nav>
      <div className="sidebar-foot">
        {import.meta.env.DEV && <a href="/swagger-ui.html" target="_blank" rel="noreferrer">API / Swagger</a>}
        <button className="button button-ghost" onClick={logout}>Выйти</button>
      </div>
    </aside>
    <main className="app-main">{children}</main>
  </div>
}
