import type { SessionMode, WorkStatus } from './common'
import type { Cost } from './finance'
import type { Coverage } from './tracking'
import type { Report } from './report'

export type ContractorFinancialStatus = 'NOT_SUBMITTED' | 'CLAIM_SUBMITTED' | 'UNDER_REVIEW' | 'APPROVED' | 'REJECTED'

export interface Contractor {
  id: string
  name: string
  contactName?: string
  phone?: string
  defaultHourlyRateRub: number
  minBillableMinutes: number
}

export interface Vehicle {
  id: string
  contractorId?: string
  name: string
  type: string
  plateNumber?: string
  gpsSourceType: string
  active: boolean
}

export interface ContractorSession {
  id: string
  settlementId: string
  settlementName: string
  operationId?: string
  operationReason?: string
  sessionMode: SessionMode
  reason: string
  vehicleName?: string
  status: WorkStatus
  financialStatus: ContractorFinancialStatus
  resultPublished: boolean
  startedAt?: string
  endedAt?: string
  cost?: Cost
  coverage: Coverage[]
  reports: Report[]
}
