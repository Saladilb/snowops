export type ResidentIssueType = 'NOT_CLEANED' | 'SNOW_BANK' | 'BLOCKED_ACCESS' | 'SLIPPERY' | 'PROPERTY_DAMAGE' | 'OTHER'
export type ResidentIssueStatus = 'NEW' | 'CONFIRMED' | 'PLANNED' | 'IN_PROGRESS' | 'RESOLVED' | 'REJECTED' | 'DUPLICATE'
export type BillingMode = 'HOURLY' | 'FIXED' | 'HOURLY_WITH_FIXED_FEE'

export interface ResidentIssue {
  id: string
  publicCode: string
  settlementId: string
  roadSegmentId?: string
  roadSegmentName: string
  linkedWorkSessionId?: string
  linkedVehicleId?: string
  linkedContractorId?: string
  linkedWeatherEventId?: string
  linkedSessionMode?: 'REAL' | 'TEST'
  linkedDriverName?: string
  linkedHourlyRateRub?: number
  repeatSessionId?: string
  type: ResidentIssueType
  status: ResidentIssueStatus
  description: string
  publicDescription?: string
  resolutionComment?: string
  publicResolutionComment?: string
  supportCount: number
  photoUrl?: string
  publicPhotoVisible: boolean
  publicationReviewRequired: boolean
  createdAt: string
  updatedAt: string
  resolvedAt?: string
  version: number
}

export interface ResidentRepeatRunPreview {
  sessionMode: 'REAL' | 'TEST'
  tariffSource: string
  tariffSourceLabel: string
  billable: boolean
  billingMode: BillingMode
  hourlyRateRub: number
  fixedFeeRub: number
  minBillableMinutes: number
  roundingMinutes: number
  nightRateMultiplierBps: number
  nightWindow?: string
  fingerprint: string
  inheritedFromPilot: boolean
  warning?: string
}

export interface ResidentIssueSummary {
  open: number
  newIssues: number
  planned: number
  inProgress: number
  resolved: number
}
