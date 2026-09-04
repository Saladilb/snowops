export type SeasonStatus = 'DRAFT' | 'ACTIVE' | 'CLOSED'
export type RecoveryPackageStatus = 'QUARANTINED' | 'ACCEPTED' | 'REJECTED'
export type RecoveryReplacementKind = 'REPAIR' | 'RESTORE'
export type NotificationChannel = 'TELEGRAM' | 'WEBHOOK'
export type NotificationEventCategory = 'OPERATIONS' | 'DRIVER' | 'GPS' | 'REPORTS' | 'FINANCE' | 'INCIDENTS' | 'SYSTEM'
export type NotificationStatus = 'PENDING' | 'RETRY' | 'SENDING' | 'DELIVERED' | 'FAILED' | 'CANCELLED'

export interface RecoveryPackage {
  id: string
  settlementId: string
  workSessionId: string
  correctiveSessionId?: string
  schemaVersion: string
  payloadSha256: string
  payloadHmacSha256?: string
  provenance: 'DRIVER_SESSION_SIGNED' | 'UNVERIFIED_IMPORT' | string
  payloadSizeBytes: number
  contentAvailable: boolean
  replacementPending: boolean
  pendingReplacementKind?: RecoveryReplacementKind
  replacementStartedAt?: string
  replacementStartedBy?: string
  contentExpiresAt?: string
  reviewDueAt?: string
  hardExpireAt?: string
  reviewOverdue: boolean
  legalHold: boolean
  purgedAt?: string
  contentRevision: number
  restoredAt?: string
  restoredBy?: string
  storageRepairCount: number
  lastStorageRepairAt?: string
  lastStorageRepairBy?: string
  gpsPointsCount: number
  mediaItemsCount: number
  lifecycleCommandPresent: boolean
  exportedAt?: string
  status: RecoveryPackageStatus
  importedBy: string
  importedAt: string
  decidedBy?: string
  decidedAt?: string
  decisionReason?: string
  version: number
}

export interface NotificationTarget {
  id: string
  settlementId: string
  channel: NotificationChannel
  name: string
  destinationMask: string
  eventCategories: NotificationEventCategory[]
  enabled: boolean
  updatedBy: string
  updatedAt: string
  version: number
}

export interface NotificationQueueSummary {
  pending: number
  retry: number
  sending: number
  failed: number
  delivered: number
  cancelled: number
  total: number
}

export interface NotificationDelivery {
  id: string
  settlementId: string
  targetId?: string
  channel: NotificationChannel
  destinationMask: string
  eventType: string
  status: NotificationStatus
  attempts: number
  nextAttemptAt: string
  sendStartedAt?: string
  deliveredAt?: string
  lastError?: string
  cancelledAt?: string
  cancelledReason?: string
  createdAt: string
  payloadRedacted: boolean
  payloadRedactedAt?: string
  deadLetteredAt?: string
  deadLetterReason?: string
  replayedFromId?: string
  replaySequence: number
  replayCount: number
  lastReplayedAt?: string
  lastReplayedBy?: string
}

export interface OnboardingStep {
  key: string
  title: string
  complete: boolean
  blocking: boolean
  detail: string
  actionPath: string
}

export interface Onboarding {
  settlementId: string
  completedSteps: number
  totalSteps: number
  readyForTestRun: boolean
  readyForRealOperation: boolean
  quarantinedRecoveryPackages: number
  steps: OnboardingStep[]
}
