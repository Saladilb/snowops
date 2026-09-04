import { useCallback, useRef, useState, type RefObject } from 'react'
import { ApiError, upload } from '../api'
import {
  enqueueEvidence,
  EvidenceQueueCapacityError,
  markEvidenceBlocked,
  queuedEvidence,
  removeEvidence,
  type QueuedEvidence,
} from '../mediaQueue'
import type { DriverSession, EvidenceMedia, EvidenceMediaType } from '../types'

interface PositionSnapshot { lat: number; lon: number; accuracyM?: number }

interface UseDriverMediaCaptureOptions {
  queueKey: string
  session: DriverSession | null
  latestPosition: RefObject<PositionSnapshot | null>
  onSessionRefresh: () => Promise<void>
  onQueueRefresh: () => Promise<void>
  onMessage: (message: string) => void
}

export function useDriverMediaCapture({
  queueKey,
  session,
  latestPosition,
  onSessionRefresh,
  onQueueRefresh,
  onMessage,
}: UseDriverMediaCaptureOptions) {
  const [cameraState, setCameraState] = useState<'disabled' | 'idle' | 'requesting' | 'ok' | 'error'>('idle')
  const videoRef = useRef<HTMLVideoElement | null>(null)
  const streamRef = useRef<MediaStream | null>(null)
  const recorderRef = useRef<MediaRecorder | null>(null)
  const photoTimer = useRef<number | null>(null)
  const videoTimer = useRef<number | null>(null)
  const mediaFlushBusy = useRef(false)
  const photoBusy = useRef(false)
  const videoBusy = useRef(false)

  const sendEvidence = useCallback(async (item: QueuedEvidence) => {
    const form = new FormData()
    const extension = item.blob.type === 'video/mp4' ? 'mp4'
      : item.mediaType === 'VIDEO' ? 'webm'
        : item.blob.type === 'image/png' ? 'png'
          : item.blob.type === 'image/webp' ? 'webp' : 'jpg'
    form.append('file', item.blob, `${item.mediaType.toLowerCase()}-${Date.now()}.${extension}`)
    form.append('mediaType', item.mediaType)
    form.append('capturedAt', item.capturedAt)
    if (item.lat != null) form.append('lat', String(item.lat))
    if (item.lon != null) form.append('lon', String(item.lon))
    if (item.accuracyM != null) form.append('accuracyM', String(item.accuracyM))
    if (item.durationSeconds != null) form.append('durationSeconds', String(item.durationSeconds))
    await upload<EvidenceMedia>('/api/driver/session/evidence', form)
  }, [])

  const flushEvidence = useCallback(async () => {
    if (mediaFlushBusy.current || !navigator.onLine) return
    mediaFlushBusy.current = true
    let uploaded = false
    try {
      for (const item of await queuedEvidence(queueKey)) {
        if (item.uploadBlockedReason) continue
        try {
          await sendEvidence(item)
          if (item.id != null) await removeEvidence(item.id)
          uploaded = true
        } catch (caught) {
          if (caught instanceof ApiError && [409, 410].includes(caught.status)) {
            await markEvidenceBlocked(item, `SERVER_INPUT_CLOSED: ${caught.message}`)
            onMessage('Сервер закрыл приём медиа. Файл сохранён в recovery-пакете и не будет удалён автоматически.')
            break
          }
          if (caught instanceof ApiError && [413, 415].includes(caught.status)) {
            await markEvidenceBlocked(item, `SERVER_REJECTED_${caught.status}: ${caught.message}`)
            onMessage('Медиа отклонено сервером, но сохранено локально для экспорта и ручного разбора.')
            continue
          }
          break
        }
      }
      await onQueueRefresh()
      if (uploaded) await onSessionRefresh()
    } finally {
      mediaFlushBusy.current = false
    }
  }, [queueKey, sendEvidence, onQueueRefresh, onSessionRefresh, onMessage])

  const clearMediaTimers = useCallback(() => {
    if (photoTimer.current != null) window.clearInterval(photoTimer.current)
    if (videoTimer.current != null) window.clearInterval(videoTimer.current)
    photoTimer.current = null
    videoTimer.current = null
  }, [])

  const storeEvidence = useCallback(async (
    blob: Blob,
    mediaType: EvidenceMediaType,
    durationSeconds?: number,
    capturedAt = new Date().toISOString(),
  ) => {
    const position = latestPosition.current
    const item: QueuedEvidence = {
      queueKey,
      blob,
      mediaType,
      capturedAt,
      durationSeconds,
      lat: position?.lat,
      lon: position?.lon,
      accuracyM: position?.accuracyM,
    }
    try {
      if (navigator.onLine) {
        try {
          await sendEvidence(item)
          await onSessionRefresh()
          return
        } catch {
          // Persist the exact media payload below. A lost response must not lose evidence.
        }
      }
      await enqueueEvidence(item)
      await onQueueRefresh()
    } catch (caught) {
      if (caught instanceof EvidenceQueueCapacityError) {
        clearMediaTimers()
        setCameraState('error')
      }
      onMessage(caught instanceof Error ? caught.message : 'Не удалось сохранить медиадоказательство')
    }
  }, [queueKey, latestPosition, sendEvidence, onSessionRefresh, onQueueRefresh, clearMediaTimers, onMessage])

  const ensureCamera = useCallback(async () => {
    if (streamRef.current?.active) {
      if (videoRef.current) videoRef.current.srcObject = streamRef.current
      setCameraState('ok')
      return true
    }
    if (!navigator.mediaDevices?.getUserMedia) {
      setCameraState('error')
      onMessage('Этот браузер не поддерживает камеру через веб-страницу.')
      return false
    }
    setCameraState('requesting')
    try {
      const stream = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: { ideal: 'environment' }, width: { ideal: 1280 }, height: { ideal: 720 } },
        audio: false,
      })
      streamRef.current = stream
      if (videoRef.current) {
        videoRef.current.srcObject = stream
        await videoRef.current.play().catch(() => undefined)
      }
      setCameraState('ok')
      return true
    } catch (caught) {
      setCameraState('error')
      onMessage(caught instanceof Error ? `Камера недоступна: ${caught.message}` : 'Камера недоступна')
      return false
    }
  }, [onMessage])

  const stopCamera = useCallback(() => {
    clearMediaTimers()
    if (recorderRef.current?.state === 'recording') recorderRef.current.stop()
    recorderRef.current = null
    streamRef.current?.getTracks().forEach(track => track.stop())
    streamRef.current = null
    if (videoRef.current) videoRef.current.srcObject = null
    setCameraState('idle')
  }, [clearMediaTimers])

  const capturePhoto = useCallback(async () => {
    const video = videoRef.current
    if (photoBusy.current || !video || video.readyState < 2 || !streamRef.current?.active) return
    photoBusy.current = true
    try {
      const sourceWidth = video.videoWidth || 1280
      const sourceHeight = video.videoHeight || 720
      const scale = Math.min(1, 1280 / sourceWidth)
      const canvas = document.createElement('canvas')
      canvas.width = Math.round(sourceWidth * scale)
      canvas.height = Math.round(sourceHeight * scale)
      canvas.getContext('2d')?.drawImage(video, 0, 0, canvas.width, canvas.height)
      const blob = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, 'image/jpeg', .78))
      if (blob) await storeEvidence(blob, 'PHOTO')
    } finally {
      photoBusy.current = false
    }
  }, [storeEvidence])

  const captureVideo = useCallback(async () => {
    const stream = streamRef.current
    if (videoBusy.current || !stream?.active || !session?.videoCaptureEnabled || typeof MediaRecorder === 'undefined') return
    videoBusy.current = true
    try {
      const mimeType = MediaRecorder.isTypeSupported('video/webm;codecs=vp8') ? 'video/webm;codecs=vp8'
        : MediaRecorder.isTypeSupported('video/webm') ? 'video/webm'
          : MediaRecorder.isTypeSupported('video/mp4') ? 'video/mp4' : ''
      if (!mimeType) {
        onMessage('Автоматические видеоклипы не поддерживаются этим браузером. Автофото продолжает работать.')
        return
      }
      const chunks: BlobPart[] = []
      const capturedAt = new Date().toISOString()
      const capturedAtMs = Date.parse(capturedAt)
      const recorder = new MediaRecorder(stream, { mimeType, videoBitsPerSecond: 1_200_000 })
      recorderRef.current = recorder
      recorder.ondataavailable = event => { if (event.data.size) chunks.push(event.data) }
      const stopped = new Promise<void>(resolve => { recorder.onstop = () => resolve() })
      recorder.start(1000)
      window.setTimeout(() => { if (recorder.state === 'recording') recorder.stop() }, session.videoClipSeconds * 1000)
      await stopped
      const blob = new Blob(chunks, { type: mimeType.startsWith('video/mp4') ? 'video/mp4' : 'video/webm' })
      const actualDurationSeconds = Math.max(1, Math.min(30, Math.ceil((Date.now() - capturedAtMs) / 1000)))
      if (blob.size) await storeEvidence(blob, 'VIDEO', actualDurationSeconds, capturedAt)
    } finally {
      recorderRef.current = null
      videoBusy.current = false
    }
  }, [session?.videoCaptureEnabled, session?.videoClipSeconds, storeEvidence, onMessage])

  const startMediaCapture = useCallback(async () => {
    if (!session?.mediaCaptureEnabled) {
      setCameraState('disabled')
      return
    }
    if (!await ensureCamera()) return
    clearMediaTimers()
    await capturePhoto()
    photoTimer.current = window.setInterval(capturePhoto, session.photoIntervalSeconds * 1000)
    if (session.videoCaptureEnabled) {
      void captureVideo()
      videoTimer.current = window.setInterval(captureVideo, session.videoIntervalSeconds * 1000)
    }
  }, [session?.mediaCaptureEnabled, session?.photoIntervalSeconds, session?.videoCaptureEnabled, session?.videoIntervalSeconds, ensureCamera, clearMediaTimers, capturePhoto, captureVideo])

  return {
    cameraState,
    videoRef,
    ensureCamera,
    startMediaCapture,
    stopCamera,
    flushEvidence,
    storeEvidence,
  }
}
