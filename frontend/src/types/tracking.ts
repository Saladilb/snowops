import type { BillingMode, CoverageStatus, RoadPriority, SessionMode, WorkStatus } from './common'
import type { AuditEvent } from './audit'
import type { EvidenceMedia } from './evidence'
import type { Cost } from './finance'
import type { Report } from './report'

export interface GpsPoint { recordedAt: string; lat: number; lon: number; accuracyM?: number; speedMps?: number }

export interface Coverage {
  roadSegmentId: string
  roadName: string
  priority: RoadPriority
  status: CoverageStatus
  coveragePercent: number
  gpsPointsCount: number
  evidenceScore: number
  firstSeenAt?: string
  lastSeenAt?: string
  notes?: string
  manualOverride: boolean
  coverageMethod: string
  confidenceReason?: string
  matchedDistanceMeters: number
  matchedDurationSeconds: number
  lowAccuracyPointsCount: number
  gpsGapCount: number
  automaticStatus: CoverageStatus
  automaticCoveragePercent: number
  automaticEvidenceScore: number
  finalStatus: CoverageStatus
  decisionSource: 'AUTOMATIC' | 'MANUAL' | string
  overrideReason?: string
  overrideBy?: string
  overrideAt?: string
  passCount: number
  longestContinuousPassMeters: number
  ambiguousPointsCount: number
  suspiciousPointsCount: number
  trustedPointsCount: number
  weakPointsCount: number
  version: number
}

export interface QualityWarning {
  code: string
  severity: 'HIGH' | 'MEDIUM' | 'INFO' | string
  message: string
}

export interface WorkSession {
  id: string
  settlementId: string
  settlementName: string
  operationId?: string
  operationReason?: string
  correctiveParentSessionId?: string
  settlementTimezone: string
  weatherEventId?: string
  weatherEventType?: string
  cleaningPlanId?: string
  cleaningPlanName?: string
  contractorId?: string
  contractorName?: string
  vehicleId?: string
  vehicleName?: string
  driverName?: string
  status: WorkStatus
  sessionMode: SessionMode
  reason: string
  startedAt?: string
  endedAt?: string
  driverInputDeadlineAt?: string
  driverSyncReportedAt?: string
  driverSyncConfirmedAt?: string
  driverInputClosedAt?: string
  driverInputClosedBy?: string
  driverInputCloseReason?: string
  driverPendingGpsCount: number
  driverPendingMediaCount: number
  driverLastLocalGpsAt?: string
  hourlyRateRub: number
  minBillableMinutes: number
  billingMode: BillingMode
  fixedFeeRub: number
  roundingMinutes: number
  plannedComment?: string
  driverComment?: string
  adminComment?: string
  publicComment?: string
  createdAt: string
  driverPath?: string
  driverTokenIssuedAt?: string
  driverTokenExpiresAt?: string
  driverTokenRevokedAt?: string
  gpsHealthStatus?: 'UNKNOWN' | 'OK' | 'DELAYED' | 'LOST'
  lastGpsReceivedAt?: string
  coverageRecalculatedAt?: string
  track: GpsPoint[]
  coverage: Coverage[]
  cost?: Cost
  qualityWarnings: QualityWarning[]
  reports: Report[]
  canManageActions: boolean
  auditEvents: AuditEvent[]
  mediaCaptureEnabled: boolean
  photoIntervalSeconds: number
  videoCaptureEnabled: boolean
  videoClipSeconds: number
  videoIntervalSeconds: number
  evidence: EvidenceMedia[]
  version: number
}

export interface DriverSession {
  id: string
  settlementName: string
  settlementTimezone: string
  sessionMode: SessionMode
  reason: string
  planName?: string
  vehicleName?: string
  status: WorkStatus
  startedAt?: string
  endedAt?: string
  driverInputDeadlineAt?: string
  driverSyncReportedAt?: string
  driverSyncConfirmedAt?: string
  driverInputClosedAt?: string
  driverInputCloseReason?: string
  driverPendingGpsCount: number
  driverPendingMediaCount: number
  driverLastLocalGpsAt?: string
  plannedComment?: string
  gpsPointsReceived: number
  gpsHealth: 'UNKNOWN' | 'OK' | 'DELAYED' | 'LOST'
  lastGpsAt?: string
  evidenceReceived: number
  mediaCaptureEnabled: boolean
  photoIntervalSeconds: number
  videoCaptureEnabled: boolean
  videoClipSeconds: number
  videoIntervalSeconds: number
  mediaNotice: string
  privacyNotice: string
  driverTokenExpiresAt?: string
  driverConsentAcceptedAt?: string
  driverConsentName?: string
  driverConsentTextVersion?: string
  driverConsentText: string
  recoverySigningSecret?: string
}
