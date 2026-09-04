import type { RefObject } from 'react'

interface Props {
  enabled: boolean
  cameraState: 'disabled' | 'idle' | 'requesting' | 'ok' | 'error'
  videoRef: RefObject<HTMLVideoElement>
  photoIntervalSeconds: number
  videoCaptureEnabled: boolean
  videoClipSeconds: number
  evidenceReceived: number
  buffered: number
  blocked?: number
  onStart: () => void
}

export function DriverMediaStatus({ enabled, cameraState, videoRef, photoIntervalSeconds, videoCaptureEnabled,
  videoClipSeconds, evidenceReceived, buffered, blocked = 0, onStart }: Props) {
  if (!enabled) return null
  const stateLabel = cameraState === 'ok' ? 'Камера работает'
    : cameraState === 'requesting' ? 'Запрашиваем камеру'
      : cameraState === 'error' ? 'Камера недоступна' : 'Камера выключена'
  return <div className={`media-capture media-${cameraState}`} role="status" aria-live="polite">
    <div className="media-preview"><video ref={videoRef} autoPlay muted playsInline /><span>{stateLabel}</span></div>
    <div className="media-capture-copy">
      <b>Автофото каждые {photoIntervalSeconds} сек{videoCaptureEnabled ? ` · видеоклип ${videoClipSeconds} сек` : ''}</b>
      <small>{evidenceReceived} загружено · {buffered} в офлайн-буфере{blocked > 0 ? ` · ${blocked} только для recovery` : ''}</small>
      {cameraState !== 'ok' && <button type="button" className="button button-ghost" onClick={onStart}>Включить камеру</button>}
    </div>
  </div>
}
