import { readDriverRecoveryCommand, removeDriverCommand } from './driverCommandQueue'
import { clearGpsQueue, exportGpsJsonl } from './gpsQueue'
import { clearEvidenceQueue, queuedEvidence } from './mediaQueue'
import { clearLastLocalGpsAt } from './driverStorage'
import type { DriverSession } from './types'
import { sha256BlobIncrementally } from './incrementalSha256'

const encoder = new TextEncoder()
const hex = (bytes: ArrayBuffer) => Array.from(new Uint8Array(bytes), byte => byte.toString(16).padStart(2, '0')).join('')
const sha256Bytes = async (value: BufferSource) => {
  if (!globalThis.crypto?.subtle) throw new Error('Браузер не поддерживает проверяемый SHA-256 recovery-пакета')
  return hex(await globalThis.crypto.subtle.digest('SHA-256', value))
}
const sha256Text = (value: string) => sha256Bytes(encoder.encode(value))
const hmacSha256Hex = async (value: string, secret: string) => {
  if (!globalThis.crypto?.subtle) throw new Error('Браузер не поддерживает подпись recovery-пакета')
  const key = await globalThis.crypto.subtle.importKey('raw', encoder.encode(secret), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign'])
  return hex(await globalThis.crypto.subtle.sign('HMAC', key, encoder.encode(value)))
}

export interface RecoveryExportReceipt {
  filename: string
  payloadSha256: string
  sizeBytes: number
  exportedAt: string
  storageConfirmation: 'FILE_SYSTEM_CONFIRMED' | 'DOWNLOAD_INITIATED' | 'USER_CONFIRMED_DOWNLOAD'
}

async function saveBundle(bundle: Blob, filename: string): Promise<'FILE_SYSTEM_CONFIRMED' | 'DOWNLOAD_INITIATED'> {
  const picker = (window as Window & { showSaveFilePicker?: (options: unknown) => Promise<{ createWritable: () => Promise<{ write: (value: Blob) => Promise<void>; close: () => Promise<void> }> }> }).showSaveFilePicker
  if (picker) {
    const handle = await picker({ suggestedName: filename, types: [{ description: 'SnowOps recovery', accept: { 'application/vnd.snowops.recovery': ['.snowops-recovery'] } }] })
    const writable = await handle.createWritable()
    await writable.write(bundle)
    await writable.close()
    return 'FILE_SYSTEM_CONFIRMED'
  }
  const url = URL.createObjectURL(bundle)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  document.body.appendChild(link)
  link.click()
  link.remove()
  setTimeout(() => URL.revokeObjectURL(url), 60_000)
  return 'DOWNLOAD_INITIATED'
}

export async function exportDriverRecovery(queueKey: string, session: DriverSession): Promise<RecoveryExportReceipt> {
  const [gps, media, command] = await Promise.all([exportGpsJsonl(queueKey), queuedEvidence(queueKey), readDriverRecoveryCommand(queueKey)])
  const exportedAt = new Date().toISOString()
  const lifecycleCommandJson = command ? JSON.stringify(command) : ''
  const mediaManifest = []
  for (const item of media) {
    const signedMetadataJson = JSON.stringify({ mediaType: item.mediaType, capturedAt: item.capturedAt, lat: item.lat, lon: item.lon, accuracyM: item.accuracyM, durationSeconds: item.durationSeconds, uploadBlockedReason: item.uploadBlockedReason, uploadBlockedAt: item.uploadBlockedAt })
    mediaManifest.push({ id: String(item.id ?? crypto.randomUUID()), mimeType: item.blob.type || 'application/octet-stream', sizeBytes: item.blob.size, sha256: await sha256BlobIncrementally(item.blob), signedMetadataJson })
  }
  let digestMaterial = `snowops-driver-recovery-payload-v5\n${session.id}\n${exportedAt}\n${gps.sha256}\n${await sha256Text(lifecycleCommandJson)}\n`
  for (const item of mediaManifest) digestMaterial += `${item.id}\t${item.sizeBytes}\t${item.sha256}\t${item.mimeType}\t${await sha256Text(item.signedMetadataJson)}\n`
  const payloadSha256 = await sha256Text(digestMaterial)
  const manifest = {
    schema: 'snowops-driver-recovery-v5', payloadSchema: 'snowops-driver-recovery-payload-v5', exportedAt,
    session: { id: session.id, settlementName: session.settlementName, status: session.status, startedAt: session.startedAt, endedAt: session.endedAt, driverInputDeadlineAt: session.driverInputDeadlineAt, driverInputClosedAt: session.driverInputClosedAt, driverInputCloseReason: session.driverInputCloseReason },
    gpsFormat: 'JSONL', gpsPointsCount: gps.count, gpsSizeBytes: gps.sizeBytes, gpsSha256: gps.sha256,
    lifecycleCommandJson: lifecycleCommandJson || null, media: mediaManifest, payloadSha256,
    payloadHmacSha256: session.recoverySigningSecret ? await hmacSha256Hex(payloadSha256, session.recoverySigningSecret) : null,
    provenance: session.recoverySigningSecret ? 'DRIVER_SESSION_SIGNED' : 'UNVERIFIED_IMPORT',
    warning: 'Подпись подтверждает владение секретом водительской сессии, но не аппаратную достоверность GPS. Файл передавайте только ответственному.',
  }
  const manifestJson = JSON.stringify(manifest)
  const parts: BlobPart[] = [`SNOWOPS-RECOVERY-V5\n${encoder.encode(manifestJson).byteLength}\n`, manifestJson, '\n', `SNOWOPS-GPS\t${gps.sizeBytes}\t${gps.sha256}\n`, ...gps.parts, '\n']
  media.forEach((item, index) => { const metadata = mediaManifest[index]; parts.push(`SNOWOPS-MEDIA\t${metadata.id}\t${metadata.sizeBytes}\t${metadata.sha256}\n`, item.blob, '\n') })
  const bundle = new Blob(parts, { type: 'application/vnd.snowops.recovery' })
  const filename = `snowops-recovery-${session.id}-${exportedAt.replace(/[:.]/g, '-')}.snowops-recovery`
  const storageConfirmation = await saveBundle(bundle, filename)
  return { filename, payloadSha256, sizeBytes: bundle.size, exportedAt, storageConfirmation }
}

export async function clearDriverRecovery(queueKey: string) {
  await Promise.all([clearGpsQueue(queueKey), clearEvidenceQueue(queueKey), removeDriverCommand(queueKey)])
  clearLastLocalGpsAt(queueKey)
}
