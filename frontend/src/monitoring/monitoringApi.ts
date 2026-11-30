import { useEffect, useState } from 'react'

interface Summary {
  serviceId: string
  name: string
  state: string
  checks: number
  successful: number
  averageLatencyMs: number | null
  lastChecked: string | null
  recovered?: number
  averageRecoveryMs?: number | null
}

export interface Report {
  schedulerEnabled: boolean
  services: Summary[]
}

async function load(workspaceId: string, signal: AbortSignal): Promise<Report> {
  const response = await fetch('/api/v1/monitoring/summary', {
    signal,
    cache: 'no-store',
    mode: 'same-origin',
    credentials: 'same-origin',
    redirect: 'error',
    headers: { 'X-Workspace-Id': workspaceId },
  })
  if (!response.ok) throw new Error('Monitoring unavailable')
  const report = await response.json() as Report
  if (!Array.isArray(report.services)) throw new Error('Invalid monitoring response')
  return report
}


const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

export function useMonitoring(workspaceId: string) {
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<{ workspaceId: string; report: Report | null; failed: boolean; revision: number } | null>(null)
  useEffect(() => {
    if (workspaceId.length !== 36 || !UUID_PATTERN.test(workspaceId)) return
    const controller = new AbortController()
    void load(workspaceId, controller.signal).then(report => {
      if (!controller.signal.aborted) setResult({ workspaceId, report, failed: false, revision })
    }).catch(() => {
      if (!controller.signal.aborted) setResult({ workspaceId, report: null, failed: true, revision })
    })
    return () => controller.abort()
  }, [workspaceId, revision])

  const current = result?.workspaceId === workspaceId && result.revision === revision ? result : null
  return { current, refresh: () => setRevision(value => value + 1) }
}
