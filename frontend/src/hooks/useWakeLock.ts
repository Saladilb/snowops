import { useCallback, useRef } from 'react'

interface WakeLockHandle {
  released: boolean
  release(): Promise<void>
  addEventListener(type: 'release', listener: () => void): void
}

type NavigatorWithWakeLock = Navigator & {
  wakeLock?: { request(type: 'screen'): Promise<WakeLockHandle> }
}

export function useWakeLock(onUnavailable: () => void) {
  const wakeLock = useRef<WakeLockHandle | null>(null)

  const acquireWakeLock = useCallback(async () => {
    const wakeLockApi = (navigator as NavigatorWithWakeLock).wakeLock
    if (!wakeLockApi || document.visibilityState !== 'visible' || wakeLock.current && !wakeLock.current.released) return
    try {
      const handle = await wakeLockApi.request('screen')
      wakeLock.current = handle
      handle.addEventListener('release', () => {
        if (wakeLock.current === handle) wakeLock.current = null
      })
    } catch {
      onUnavailable()
    }
  }, [onUnavailable])

  const releaseWakeLock = useCallback(() => {
    const current = wakeLock.current
    wakeLock.current = null
    if (current && !current.released) void current.release().catch(() => undefined)
  }, [])

  return { acquireWakeLock, releaseWakeLock }
}
