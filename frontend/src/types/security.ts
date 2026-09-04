import type { UserRole } from './common'

export interface UserMembership {
  id: string
  organizationId?: string
  settlementId?: string
  contractorId?: string
  role: UserRole
  active: boolean
}

export interface AuthUser { username: string; roles: string[]; memberships: UserMembership[] }
export interface AdminUser { id: string; username: string; displayName?: string; email?: string; active: boolean; memberships: UserMembership[]; createdAt: string }
