import { beginAdminAction, completeAdminAction, failAdminAction, type PendingAdminAction } from './actionIdempotency'
export class ApiError extends Error {
  constructor(public status: number, message: string, public code?: string, public details?: Record<string, unknown>, public requestId?: string) {
    super(message)
  }
}

let csrfToken: string | null = null
let csrfRequest: Promise<string> | null = null

async function adminCsrfToken(): Promise<string> {
  if (csrfToken) return csrfToken
  if (!csrfRequest) {
    csrfRequest = fetch('/api/auth/csrf', { credentials: 'include' })
      .then(async response => {
        if (!response.ok) throw new ApiError(response.status, `Не удалось получить CSRF-токен (${response.status})`)
        const result = await response.json() as { token: string }
        csrfToken = result.token
        return result.token
      })
      .finally(() => { csrfRequest = null })
  }
  return csrfRequest
}


function addDriverRequestGuard(headers: Headers, path: string, method: string): void {
  if (path.startsWith('/api/driver/') && !['GET', 'HEAD', 'OPTIONS'].includes(method.toUpperCase())) {
    headers.set('X-SnowOps-Driver-Request', '1')
  }
}

function requiresCsrf(path: string, method: string): boolean {
  return !['GET', 'HEAD', 'OPTIONS'].includes(method.toUpperCase())
    && path !== '/api/auth/login'
    && !path.startsWith('/api/driver/')
}

async function errorFrom(response: Response): Promise<ApiError> {
  let message = `Ошибка ${response.status}`
  let code: string | undefined
  let details: Record<string, unknown> | undefined
  let requestId: string | undefined
  const text = await response.text()
  if (text) {
    try {
      const body = JSON.parse(text) as { detail?: string; message?: string; code?: string; errors?: Record<string, unknown>; requestId?: string }
      message = body.detail || body.message || message
      code = body.code
      details = body.errors
      requestId = body.requestId
    } catch {
      message = text
    }
  }
  return new ApiError(response.status, requestId ? `${message} · код обращения ${requestId}` : message, code, details, requestId)
}

export async function api<T>(path: string, init: RequestInit = {}, retriedCsrf = false,
                             pendingAction?: PendingAdminAction | null): Promise<T> {
  const headers = new Headers(init.headers)
  const method = init.method || 'GET'
  const csrfRequired = requiresCsrf(path, method)
  addDriverRequestGuard(headers, path, method)
  const action = pendingAction === undefined && !headers.has('Idempotency-Key')
    ? await beginAdminAction(method, path, init.body) : pendingAction || null
  if (action && !headers.has('Idempotency-Key')) headers.set('Idempotency-Key', action.idempotencyKey)
  if (csrfRequired) headers.set('X-XSRF-TOKEN', await adminCsrfToken())
  if (init.body && !headers.has('Content-Type')) headers.set('Content-Type', 'application/json')
  const response = await fetch(path, { ...init, headers, credentials: 'include' })
  if (!response.ok) {
    if (csrfRequired && response.status === 403 && !retriedCsrf) {
      csrfToken = null
      return api<T>(path, { ...init, headers }, true, action)
    }
    const error = await errorFrom(response)
    failAdminAction(action, response.status, error.code)
    throw error
  }
  if (response.status === 204) {
    completeAdminAction(action)
    return undefined as T
  }
  const result = await response.json() as T
  completeAdminAction(action)
  return result
}

export const post = <T>(path: string, body?: unknown) => api<T>(path, {
  method: 'POST',
  body: body === undefined ? undefined : JSON.stringify(body),
})

export const put = <T>(path: string, body: unknown) => api<T>(path, { method: 'PUT', body: JSON.stringify(body) })
export const patch = <T>(path: string, body: unknown) => api<T>(path, { method: 'PATCH', body: JSON.stringify(body) })
export const remove = <T = void>(path: string) => api<T>(path, { method: 'DELETE' })

export async function upload<T>(path: string, body: FormData, retriedCsrf = false): Promise<T> {
  const headers = new Headers()
  const csrfRequired = requiresCsrf(path, 'POST')
  addDriverRequestGuard(headers, path, 'POST')
  if (csrfRequired) headers.set('X-XSRF-TOKEN', await adminCsrfToken())
  const response = await fetch(path, { method: 'POST', body, headers, credentials: 'include' })
  if (!response.ok) {
    if (csrfRequired && response.status === 403 && !retriedCsrf) {
      csrfToken = null
      return upload<T>(path, body, true)
    }
    throw await errorFrom(response)
  }
  return response.json() as Promise<T>
}
