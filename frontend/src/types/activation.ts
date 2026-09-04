import type { WorkSession } from './tracking'

export type ProductMode = 'FIRST_SNOWFALL' | 'SETTLEMENT' | 'MULTI_SITE' | 'MUNICIPAL' | 'ADVANCED'
export type ActivationStatus = 'SETUP' | 'READY' | 'FIRST_RUN_ACTIVE' | 'RESULT_READY' | 'COMPLETED' | 'OFFER_SHOWN' | 'INTEREST_CONFIRMED' | 'COMMERCIAL_REVIEW' | 'CONTRACTED' | 'SEASON_ACTIVE' | 'DECLINED' | 'EXPIRED'

export interface Activation {
  campaignId?: string
  settlementId: string
  productMode: ProductMode
  status: ActivationStatus
  createdAt?: string
  expiresAt?: string
  completedSteps: number
  totalSteps: number
  roadsReady: boolean
  planReady: boolean
  resourcesReady: boolean
  seasonReady: boolean
  telegramReady: boolean
  firstRunReady: boolean
  resultReady: boolean
  roadsCount: number
  priorityRoadsCount: number
  planId?: string
  contractorId?: string
  vehicleId?: string
  seasonBudgetId?: string
  publicPath: string
  seasonOfferRub: number
  offerValidUntil?: string
  offerTerms: string
  firstSession?: WorkSession
  nextAction: string
  nextActionPath: string
}

export interface TelegramPairing {
  configured: boolean
  paired: boolean
  deepLink?: string
  targetMask?: string
  expiresAt?: string
}
