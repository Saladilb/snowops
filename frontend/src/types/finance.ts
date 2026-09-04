import type { BillingMode } from './common'

export interface Cost {
  totalMinutes: number
  activeMovementMinutes: number
  stoppedMinutes: number
  billableMinutes: number
  hourlyRateRub: number
  minBillableMinutes: number
  billingMode: BillingMode
  fixedFeeRub: number
  roundingMinutes: number
  calculatedAmountRub: number
  contractorClaimedAmountRub?: number
  approvedAmountRub?: number
  approvalStatus: string
  adjustmentReason?: string
  disclaimer: string
  approvalScopeExposureRub?: number
  approvalThresholdRub?: number
  splitGuardTriggered?: boolean
}

export interface WorkOperation {
  id: string
  settlementId: string
  settlementName: string
  weatherEventId?: string
  status: string
  reason: string
  startedAt?: string
  endedAt?: string
  responseSlaMinutes?: number
  actualResponseMinutes?: number
  slaBreached?: boolean
  plannedBudgetRub?: number
  calculatedAmountRub?: number
  approvedAmountRub?: number
  effectiveForecastAmountRub?: number
  materialAmountRub?: number
  totalForecastAmountRub?: number
  unpricedMaterials: number
  approvedSessions: number
  costedSessions: number
  workSessionIds: string[]
  activeSessions: number
  plannedCorrectiveSessions: number
  completedSessionsAwaitingReview: number
  reviewedSessionsAwaitingPublication: number
  sessionsAwaitingDriverSync: number
  openIncidents: number
  openFinancialDisputes: number
  createdAt: string
  version: number
}

export interface SeasonCloseSnapshot {
  snapshotAt: string
  source: 'LIVE_CAPTURED' | 'MIGRATED_AGGREGATE' | 'MIGRATED_UNAVAILABLE' | string
  publishedSessions: number
  completedOperations: number
  totalBillableMinutes: number
  totalCalculatedAmountRub: number
  totalApprovedAmountRub: number
  totalMaterialAmountRub: number
  totalOperationSpendRub: number
  priorityCoveragePercent: number
  residentialCoveragePercent: number
  incidentCount: number
  homesCountSnapshot?: number
  firstPublishedAt?: string
  lastPublishedAt?: string
}

export interface SeasonBudget {
  id: string
  settlementId: string
  seasonStart: string
  seasonEnd: string
  budgetRub: number
  approvedSpentRub: number
  adjustmentTotalRub: number
  effectiveSpentRub: number
  remainingRub: number
  warningThresholdPercent: number
  status: import('./operational').SeasonStatus
  activatedAt?: string
  activatedBy?: string
  closedAt?: string
  closedBy?: string
  closeReason?: string
  closeSnapshot?: SeasonCloseSnapshot
  copiedFromId?: string
  version: number
}


export interface SeasonAdjustment {
  id: string
  seasonBudgetId: string
  category: 'WORK' | 'MATERIAL' | 'OTHER'
  amountRub: number
  reason: string
  publicExplanation: string
  referenceText?: string
  reversesAdjustmentId?: string
  status: 'PENDING_APPROVAL' | 'APPROVED' | 'REJECTED'
  createdBy: string
  createdAt: string
  reviewedBy?: string
  reviewedAt?: string
  reviewReason?: string
  approvalScopeExposureRub: number
  approvalThresholdRub?: number
  splitGuardTriggered: boolean
}

export interface OperationMaterial {
  id: string
  operationId: string
  workSessionId?: string
  materialType: string
  quantity: number
  unit: string
  unitPriceRub?: number
  totalAmountRub?: number
  comment?: string
  createdBy: string
  createdAt: string
  version: number
}

export interface OperationIncident {
  id: string
  operationId: string
  workSessionId?: string
  incidentType: string
  status: string
  description: string
  lat?: number
  lon?: number
  occurredAt: string
  resolvedAt?: string
  resolution?: string
  createdBy: string
  version: number
}

export interface FinancialDispute {
  id?: string
  workSessionId: string
  status: string
  claimedAmountRub?: number
  calculatedAmountRub?: number
  resolvedAmountRub?: number
  reason?: string
  resolution?: string
  openedBy?: string
  openedAt?: string
  resolvedBy?: string
  resolvedAt?: string
  version: number
}

export interface OperationSessionSummary {
  id: string
  correctiveParentSessionId?: string
  sessionMode: import('./common').SessionMode
  status: string
  vehicleName?: string
  contractorName?: string
  driverName?: string
  startedAt?: string
  endedAt?: string
  calculatedAmountRub?: number
  approvedAmountRub?: number
  approvalStatus?: string
  driverInputDeadlineAt?: string
  driverSyncReportedAt?: string
  driverSyncConfirmedAt?: string
  driverInputClosedAt?: string
  driverInputCloseReason?: string
  driverPendingGpsCount: number
  driverPendingMediaCount: number
}

export interface OperationWorkspace {
  operation: WorkOperation
  settlement: import('./settlement').Settlement
  sessions: OperationSessionSummary[]
  materials: OperationMaterial[]
  incidents: OperationIncident[]
  disputes: FinancialDispute[]
}
