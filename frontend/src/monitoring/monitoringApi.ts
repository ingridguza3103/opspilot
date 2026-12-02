import { sessionFetch } from '../shared/api/session'
import { useCallback, useEffect, useState } from 'react'

export interface Summary {
  serviceId: string
  name: string
  state: string
  checks: number
  successful: number
  averageLatencyMs: number | null
  lastChecked: string | null
  lastFailure?: string | null
  manualChecks?: number
  recovered?: number
  averageRecoveryMs?: number | null
}

export interface Report {
  schedulerEnabled: boolean
  services: Summary[]
}

async function load(workspaceId: string, signal: AbortSignal): Promise<Report> {
  const response = await sessionFetch('/api/v1/monitoring/summary', {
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

  const current = result?.workspaceId === workspaceId ? result : null
  const refresh = useCallback(() => setRevision(value => value + 1), [])
  return { current, refresh }
}

export async function runMonitoring(workspaceId: string, serviceId?: string) {
  if (workspaceId.length !== 36 || !UUID_PATTERN.test(workspaceId)) throw new Error('Invalid workspace.')
  const security = { mode: 'same-origin', credentials: 'same-origin', redirect: 'error', cache: 'no-store' } as const
  const csrf = await fetch('/api/v1/auth/csrf', security)
  if (!csrf.ok) throw new Error('Unable to obtain security token.')
  const token = await csrf.json() as { headerName: string; token: string }
  const response = await sessionFetch('/api/v1/monitoring/run', {
    ...security, method: 'POST', headers: { [token.headerName]: token.token, 'X-Workspace-Id': workspaceId, 'Content-Type': 'application/json' },
    body: JSON.stringify({ serviceId }),
  })
  if (!response.ok) throw new Error('Unable to queue checks. Check permissions and monitoring settings.')
  return response.json() as Promise<{ queued: number; unavailable: number }>
}
