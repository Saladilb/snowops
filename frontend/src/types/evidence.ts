import type { EvidenceMediaType, EvidenceStatus } from './common'

export interface EvidenceMedia {
  id: string
  workSessionId: string
  roadSegmentId?: string
  roadSegmentName?: string
  mediaType: EvidenceMediaType
  status: EvidenceStatus
  capturedAt: string
  lat?: number
  lon?: number
  accuracyM?: number
  durationSeconds?: number
  mimeType: string
  sizeBytes: number
  publicVisible: boolean
  moderationNote?: string
  expiresAt: string
  contentUrl?: string
}
