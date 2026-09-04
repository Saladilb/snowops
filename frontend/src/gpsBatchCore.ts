export interface GpsPayloadPoint {
  recordedAt: string
  lat: number
  lon: number
  accuracyM?: number
  speedMps?: number
  headingDeg?: number
  batteryLevel?: number
  source?: string
  deviceId?: string
  sequenceNumber?: number
  signature?: string
}

export interface GpsBatchReceipt {
  total: number
  accepted: number
  suspicious: number
  rejected: number
  coverageRecalculationQueued: boolean
  reasons: string[]
  receiptId: string
  clientBatchId: string
  payloadSha256: string
  duplicate: boolean
}

function canonicalNumber(input: number): string {
  if (!Number.isFinite(input)) throw new Error('GPS-пакет содержит некорректное число.')
  if (Object.is(input, -0)) return '0'
  const raw = String(input)
  if (!/[eE]/.test(raw)) return raw
  const [coefficient, exponentText] = raw.toLowerCase().split('e')
  const exponent = Number(exponentText)
  const negative = coefficient.startsWith('-')
  const unsigned = negative ? coefficient.slice(1) : coefficient
  const [integerPart, fractionPart = ''] = unsigned.split('.')
  const digits = `${integerPart}${fractionPart}`
  const decimalIndex = integerPart.length + exponent
  const expanded = decimalIndex <= 0
    ? `0.${'0'.repeat(-decimalIndex)}${digits}`
    : decimalIndex >= digits.length
      ? `${digits}${'0'.repeat(decimalIndex - digits.length)}`
      : `${digits.slice(0, decimalIndex)}.${digits.slice(decimalIndex)}`
  return `${negative ? '-' : ''}${expanded}`
}


function canonicalInstant(input: string): string {
  const date = new Date(input)
  if (!Number.isFinite(date.getTime())) throw new Error('GPS-пакет содержит некорректное время.')
  const iso = date.toISOString()
  return iso.endsWith('.000Z') ? `${iso.slice(0, -5)}Z` : iso
}

const value = (input: unknown) => input == null ? '' : typeof input === 'number' ? canonicalNumber(input) : String(input)
const uuidPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i

export function canonicalGpsPayload(points: GpsPayloadPoint[]): string {
  return points.map(point => [
    canonicalInstant(point.recordedAt),
    value(point.lat),
    value(point.lon),
    value(point.accuracyM),
    value(point.speedMps),
    value(point.headingDeg),
    value(point.batteryLevel),
    value(point.source),
    value(point.deviceId),
    value(point.sequenceNumber),
    value(point.signature),
  ].join('\u001f')).join('\u001e')
}

export async function gpsPayloadSha256(points: GpsPayloadPoint[]): Promise<string> {
  if (!globalThis.crypto?.subtle) throw new Error('Криптографическая проверка GPS-пакета недоступна в этом браузере.')
  const digest = await globalThis.crypto.subtle.digest('SHA-256', new TextEncoder().encode(canonicalGpsPayload(points)))
  return [...new Uint8Array(digest)].map(byte => byte.toString(16).padStart(2, '0')).join('')
}

export function createGpsBatchId(): string {
  if (globalThis.crypto?.randomUUID) return globalThis.crypto.randomUUID()
  if (!globalThis.crypto?.getRandomValues) throw new Error('Надёжный генератор идентификатора GPS-пакета недоступен.')
  const bytes = globalThis.crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = [...bytes].map(byte => byte.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}

export function verifyGpsBatchReceipt(receipt: GpsBatchReceipt, batchId: string, payloadSha256: string, total: number): boolean {
  return uuidPattern.test(receipt.receiptId)
    && receipt.clientBatchId === batchId
    && receipt.payloadSha256 === payloadSha256
    && receipt.total === total
    && receipt.accepted >= 0
    && receipt.suspicious >= 0
    && receipt.rejected >= 0
    && receipt.accepted + receipt.suspicious + receipt.rejected <= receipt.total
}
