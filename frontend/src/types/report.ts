import type { SessionMode, WorkStatus } from './common'
import type { Cost } from './finance'
import type { EvidenceMedia } from './evidence'
import type { RoadSegment, Settlement } from './settlement'
import type { ResidentIssue, ResidentIssueSummary } from './residentIssue'

export interface Report {
  id: string
  type: string
  status: string
  title: string
  summary: string
  publicUrl?: string
  generatedAt: string
  publishedAt?: string
  snapshotSha256?: string
  snapshotVersion?: number
  publishedBy?: string
  revision: number
  supersedesReportId?: string
  replacedByReportId?: string
  correctionReason?: string
  revokedAt?: string
  revokedBy?: string
  snapshotHmacSha256?: string
}

export interface PublicMetrics {
  priorityCoveragePercent: number
  residentialCoveragePercent: number
  disputedSegments: number
  calculatedAmountRub?: number
  approvedAmountRub?: number
  costPerHomeRub?: number
}

export interface PublicSession {
  id: string
  status: WorkStatus
  sessionMode: SessionMode
  reason: string
  weatherEventType?: string
  startedAt?: string
  endedAt?: string
  publicComment?: string
  cost?: Cost
  metrics: PublicMetrics
  evidence: EvidenceMedia[]
}

export interface PublicSeasonAdjustment {
  id: string
  category: string
  amountRub: number
  reason: string
  referenceText?: string
  reversesAdjustmentId?: string
  createdAt: string
}

export interface PublicSeasonSummary {
  seasonBudgetId?: string
  seasonStart?: string
  seasonEnd?: string
  snapshotSource?: string
  historicalDataConfirmed: boolean
  homesCountSnapshot?: number
  publishedSessions: number
  totalBillableMinutes: number
  totalCalculatedAmountRub: number
  totalApprovedAmountRub: number
  totalMaterialAmountRub: number
  baseOperationSpendRub: number
  seasonAdjustmentRub: number
  totalOperationSpendRub: number
  totalCostPerHomeRub?: number
  firstPublishedAt?: string
  lastPublishedAt?: string
  adjustments: PublicSeasonAdjustment[]
}

export interface PublicSeasonArchiveItem {
  seasonBudgetId: string
  seasonStart: string
  seasonEnd: string
  snapshotSource?: string
  historicalDataConfirmed: boolean
  homesCountSnapshot?: number
  baseOperationSpendRub: number
  seasonAdjustmentRub: number
  totalOperationSpendRub: number
  totalCostPerHomeRub?: number
  adjustments: PublicSeasonAdjustment[]
}

export interface PublicRoadSummary {
  totalInScope: number
  likelyCleaned: number
  inProgress: number
  pending: number
  attentionRequired: number
  blocked: number
  notInScope: number
  headline: string
  detail: string
}

export interface PublicShare {
  title: string
  text: string
}

export interface PublicSettlement {
  settlement: Settlement
  winterStatus: string
  currentSession?: PublicSession
  roads: RoadSegment[]
  roadSummary: PublicRoadSummary
  share: PublicShare
  residentIssues: ResidentIssue[]
  residentIssueSummary: ResidentIssueSummary
  residentIssueIntakeOpen: boolean
  residentIssueIntakeMessage: string
  history: PublicSession[]
  seasonSummary?: PublicSeasonSummary
  seasonArchive: PublicSeasonArchiveItem[]
  dataNotice: string
}
