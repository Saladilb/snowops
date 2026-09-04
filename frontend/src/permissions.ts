import type { AuthUser, Settlement } from './types'

const MANAGE_ROLES = new Set(['SYSTEM_ADMIN', 'ORG_ADMIN', 'SETTLEMENT_ADMIN'])

export function isSystemAdmin(user?: AuthUser | null): boolean {
  return !!user && (user.roles.includes('SYSTEM_ADMIN')
    || user.memberships.some(item => item.active && item.role === 'SYSTEM_ADMIN'))
}

export function canManageSettlement(user: AuthUser | null | undefined, settlement: Settlement): boolean {
  if (!user) return false
  if (isSystemAdmin(user)) return true
  return user.memberships.some(item => item.active && MANAGE_ROLES.has(item.role)
    && ((item.role === 'ORG_ADMIN' && item.organizationId === settlement.organizationId)
      || (item.role === 'SETTLEMENT_ADMIN' && item.settlementId === settlement.id)))
}
