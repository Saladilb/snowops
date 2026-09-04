import type { AuditEventType } from './common'

export interface AuditEvent {
  id: string
  eventType: AuditEventType
  actor: string
  actorRole: string
  details?: string
  createdAt: string
}
