import type { Coordinate, PublicRoadStatus, RoadPriority } from './common'
import type { ProductMode } from './activation'

export type PublicVisibilityProfile = 'STATUS_ONLY' | 'STATUS_EVIDENCE' | 'STATUS_FINANCE' | 'FULL'
export type ResidentIssueIntakeMode = 'DISABLED' | 'PUBLISHED_ONLY' | 'ALWAYS'

export interface Settlement {
  id: string
  organizationId: string
  name: string
  addressText?: string
  region?: string
  cityOrDistrict?: string
  timezone: string
  mapCenterLat: number
  mapCenterLon: number
  mapZoom: number
  publicSlug: string
  publicEnabled: boolean
  productMode: ProductMode
  publicVisibilityProfile: PublicVisibilityProfile
  publicCompactDefault: boolean
  residentIssueIntakeMode: ResidentIssueIntakeMode
  residentIssuePhotoEnabled: boolean
  homesCount?: number
  gpsRetentionDays: number
  reportRetentionDays: number
  evidenceRetentionHours: number
  roadSegmentsCount: number
  workSessionsCount: number
  version: number
}

export interface RoadSegment {
  id: string
  name: string
  coordinates: Coordinate[]
  lengthMeters: number
  priority: RoadPriority
  winterActive: boolean
  notes?: string
  publicStatus?: PublicRoadStatus
  coveragePercent?: number
  evidenceScore?: number
}

export interface WeatherEvent {
  id: string
  type: string
  source: string
  startedAt: string
  endedAt?: string
  factText?: string
  forecastText?: string
  snowDepthCm?: number
  precipitationMm?: number
  temperatureC?: number
  windMps?: number
  comment?: string
}

export interface CleaningPlan {
  id: string
  name: string
  description?: string
  active: boolean
  segmentsCount: number
  roadSegmentIds: string[]
}

export interface OsmCoordinate { lon: number; lat: number }

export interface OsmRoadCandidate {
  osmWayId: number
  name: string
  highway: string
  lengthMeters: number
  coordinates: OsmCoordinate[]
}

export interface OsmRoadPreview {
  radiusMeters: number
  candidateCount: number
  truncated: boolean
  candidates: OsmRoadCandidate[]
}

