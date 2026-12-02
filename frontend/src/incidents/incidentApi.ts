import { sessionFetch } from '../shared/api/session'
import { useCallback, useEffect, useState } from 'react'

export type Severity = 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL'
export interface Incident { id: string; serviceName: string; severity: Severity; status: 'OPEN' | 'ACKNOWLEDGED' | 'RESOLVED'; openedAt: string; resolvedAt: string | null }
export interface Alert { id: number; incidentId: string; serviceName: string; kind: string; createdAt: string; read: boolean }
export interface Rule { serviceId: string; name: string; threshold: number; severity: Severity; enabled: boolean }
export interface Report { activeIncidents: number; unreadAlerts: number; incidents: Incident[]; alerts: Alert[]; rules: Rule[] }
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
const security = { mode: 'same-origin', credentials: 'same-origin', redirect: 'error', cache: 'no-store' } as const

async function load(workspace: string, signal: AbortSignal): Promise<Report> {
  const response = await sessionFetch('/api/v1/incidents/summary', { ...security, signal, headers: { 'X-Workspace-Id': workspace } })
  if (!response.ok) throw new Error('Unable to load incidents and alerts.')
  const report = await response.json() as Report
  if (!Array.isArray(report.incidents) || !Array.isArray(report.alerts) || !Array.isArray(report.rules)) throw new Error('Invalid incident response.')
  return report
}

type Mutation = { kind: 'transition'; incidentId: string; action: 'ACKNOWLEDGE' | 'RESOLVE' } | { kind: 'read'; alertId: number } | { kind: 'rule'; rule: Rule }
export async function changeIncident(workspace: string, mutation: Mutation) {
  if (workspace.length !== 36 || !UUID.test(workspace)) throw new Error('Invalid workspace.')
  const csrf = await fetch('/api/v1/auth/csrf', security)
  if (!csrf.ok) throw new Error('Unable to obtain security token.')
  const token = await csrf.json() as { headerName: string; token: string }
  const options = { ...security, headers: { [token.headerName]: token.token, 'X-Workspace-Id': workspace, 'Content-Type': 'application/json' } }
  let response: Response
  if (mutation.kind === 'transition') {
    response = await sessionFetch('/api/v1/incidents/transition', { ...options, method: 'POST', body: JSON.stringify({ incidentId: mutation.incidentId, action: mutation.action }) })
  } else if (mutation.kind === 'read') {
    response = await sessionFetch('/api/v1/incidents/read', { ...options, method: 'POST', body: JSON.stringify({ alertId: mutation.alertId }) })
  } else {
    response = await sessionFetch('/api/v1/incidents/rule', { ...options, method: 'PUT', body: JSON.stringify(mutation.rule) })
  }
  if (!response.ok) throw new Error('Unable to save changes. Check permissions and refresh.')
}

export function useIncidents(workspace: string, retainPrevious = false) {
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<{ workspace: string; revision: number; report: Report | null } | null>(null)
  useEffect(() => {
    if (workspace.length !== 36 || !UUID.test(workspace)) return
    const controller = new AbortController()
    void load(workspace, controller.signal).then(report => {
      if (!controller.signal.aborted) setResult({ workspace, revision, report })
    }).catch(() => {
      if (!controller.signal.aborted) setResult({ workspace, revision, report: null })
    })
    return () => controller.abort()
  }, [workspace, revision])
  const current = result?.workspace === workspace && (retainPrevious || result.revision === revision) ? result : null
  const refresh = useCallback(() => setRevision(value => value + 1), [])
  return { current, refresh }
}
