import { useEffect } from 'react'

/** Poll only in a visible, recently interactive tab, not indefinitely during idle sessions. */
export function useActiveRefresh(refresh: () => void, interval: number, enabled = true) {
  useEffect(() => {
    if (!enabled) return
    let lastActivity = Date.now()
    const activity = () => { lastActivity = Date.now() }
    const events = ['pointerdown', 'keydown', 'scroll', 'focus'] as const
    for (const event of events) window.addEventListener(event, activity, { passive: true })
    const timer = window.setInterval(() => {
      if (document.visibilityState === 'visible' && Date.now() - lastActivity < 120000) refresh()
    }, interval)
    return () => {
      window.clearInterval(timer)
      for (const event of events) window.removeEventListener(event, activity)
    }
  }, [enabled, interval, refresh])
}
