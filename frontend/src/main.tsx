import { StrictMode, useEffect, useState, type ReactNode } from 'react'
import { createRoot } from 'react-dom/client'
import { BrowserRouter, Navigate, Route, Routes, useLocation } from 'react-router-dom'
import 'leaflet/dist/leaflet.css'
import './styles.css'
import './styles/driver.css'
import './styles/operations.css'
import './styles/public.css'
import { api, ApiError } from './api'
import { Loading } from './components/Loading'
import { LoginPage } from './pages/LoginPage'
import { AdminDashboard } from './pages/AdminDashboard'
import { AdminMapPage } from './pages/AdminMapPage'
import { SessionDetailPage } from './pages/SessionDetailPage'
import { DriverPage } from './pages/DriverPage'
import { PublicPage } from './pages/PublicPage'
import { UsersPage } from './pages/UsersPage'
import { ProfilePage } from './pages/ProfilePage'
import { ContractorPage } from './pages/ContractorPage'
import { OperationsPage } from './pages/OperationsPage'
import { OperationalReadinessPage } from './pages/OperationalReadinessPage'
import { SettlementHomePage } from './pages/SettlementHomePage'
import { FirstSnowfallPage } from './pages/FirstSnowfallPage'
import { ResidentIssuesPage } from './pages/ResidentIssuesPage'
import type { AuthUser } from './types'

function StartupError({ message, onRetry }: { message: string; onRetry: () => void }) {
  return <main className="loading startup-error"><section className="panel">
    <h1>SnowOps временно недоступен</h1>
    <p className="error-text">{message}</p>
    <button type="button" className="button button-primary" onClick={onRetry}>Повторить</button>
  </section></main>
}

function Protected({ children }: { children: ReactNode }) {
  const [state, setState] = useState<'loading' | 'ok' | 'denied' | 'error'>('loading')
  const [message, setMessage] = useState('')
  const location = useLocation()
  const verify = () => {
    setState('loading')
    api('/api/auth/me').then(() => setState('ok')).catch(error => {
      if (error instanceof ApiError && error.status === 401) setState('denied')
      else {
        setMessage(error instanceof Error ? error.message : 'Не удалось проверить доступ')
        setState('error')
      }
    })
  }
  useEffect(verify, [])
  if (state === 'loading') return <Loading label="Проверяем доступ" />
  if (state === 'denied') return <Navigate to="/login" replace state={{ from: location.pathname }} />
  if (state === 'error') return <StartupError message={message} onRetry={verify} />
  return children
}

function HomeRedirect() {
  const [target, setTarget] = useState<string | null>(null)
  const [error, setError] = useState('')
  const load = () => {
    setError('')
    api<AuthUser>('/api/auth/me').then(user => {
      const adminRoles = ['SYSTEM_ADMIN', 'ORG_ADMIN', 'SETTLEMENT_ADMIN', 'SETTLEMENT_VIEWER']
      const contractorOnly = user.roles.includes('CONTRACTOR') && !user.roles.some(role => adminRoles.includes(role))
      setTarget(contractorOnly ? '/contractor' : '/admin/settlements')
    }).catch(caught => {
      if (caught instanceof ApiError && caught.status === 401) setTarget('/login')
      else setError(caught instanceof Error ? caught.message : 'Не удалось открыть SnowOps')
    })
  }
  useEffect(load, [])
  if (target) return <Navigate to={target} replace />
  if (error) return <StartupError message={error} onRetry={load} />
  return <Loading label="Открываем SnowOps" />
}

function App() {
  return <Routes>
    <Route path="/login" element={<LoginPage />} />
    <Route path="/driver" element={<DriverPage />} />
    <Route path="/p/:slug" element={<PublicPage />} />
    <Route path="/p/:slug/session/:sessionId" element={<PublicPage />} />
    <Route path="/contractor" element={<Protected><ContractorPage /></Protected>} />
    <Route path="/admin/users" element={<Protected><UsersPage /></Protected>} />
    <Route path="/admin/profile" element={<Protected><ProfilePage /></Protected>} />
    <Route path="/admin/settlements" element={<Protected><AdminDashboard /></Protected>} />
    <Route path="/admin/settlements/:id" element={<Protected><SettlementHomePage /></Protected>} />
    <Route path="/admin/settlements/:id/first-snowfall" element={<Protected><FirstSnowfallPage /></Protected>} />
    <Route path="/admin/settlements/:id/work-sessions" element={<Protected><AdminDashboard section="sessions" /></Protected>} />
    <Route path="/admin/settlements/:id/operations" element={<Protected><OperationsPage /></Protected>} />
    <Route path="/admin/operations/:operationId" element={<Protected><OperationsPage /></Protected>} />
    <Route path="/admin/settlements/:id/resources" element={<Protected><AdminDashboard section="resources" /></Protected>} />
    <Route path="/admin/settlements/:id/weather" element={<Protected><AdminDashboard section="weather" /></Protected>} />
    <Route path="/admin/settlements/:id/settings" element={<Protected><AdminDashboard section="settings" /></Protected>} />
    <Route path="/admin/settlements/:id/readiness" element={<Protected><OperationalReadinessPage /></Protected>} />
    <Route path="/admin/settlements/:id/map" element={<Protected><AdminMapPage /></Protected>} />
    <Route path="/admin/settlements/:id/issues" element={<Protected><ResidentIssuesPage /></Protected>} />
    <Route path="/admin/work-sessions/:id" element={<Protected><SessionDetailPage /></Protected>} />
    <Route path="/admin/work-sessions/:id/report" element={<Protected><SessionDetailPage /></Protected>} />
    <Route path="/" element={<HomeRedirect />} />
    <Route path="*" element={<Navigate to="/" replace />} />
  </Routes>
}

if ('serviceWorker' in navigator && import.meta.env.PROD) {
  window.addEventListener('load', () => { void navigator.serviceWorker.register('/sw.js', { updateViaCache: 'none' }) })
}

createRoot(document.getElementById('root')!).render(<StrictMode><BrowserRouter><App /></BrowserRouter></StrictMode>)
