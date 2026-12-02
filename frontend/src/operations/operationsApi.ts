import { sessionFetch } from '../shared/api/session'
import { useCallback, useEffect, useState } from 'react'
import { secureRequest, validWorkspace } from '../shared/api/csrf'

export interface OperationalEvent {
  id: number; serviceId: string | null; origin: 'USER' | 'SYSTEM' | 'WEBHOOK'; type: string;
  subject: string; detail: string; actorName: string | null; createdAt: string
}
export interface Correlation {
  incidentId: string; serviceName: string; incidentStatus: string; openedAt: string;
  deploymentId: string; deploymentTitle: string; deploymentStatus: string; source: 'GITHUB' | 'MANUAL'; deployedAt: string; lagSeconds: number
}
export interface Report { events: OperationalEvent[]; correlations: Correlation[] }

async function load(workspace: string, signal: AbortSignal): Promise<Report> {
  const response = await sessionFetch('/api/v1/operations/summary', { ...secureRequest, signal, headers: { 'X-Workspace-Id': workspace } })
  if (!response.ok) throw new Error('Unable to load operational activity.')
  const report = await response.json() as Report
  if (!Array.isArray(report.events) || !Array.isArray(report.correlations)) throw new Error('Invalid operational activity.')
  return report
}

export function useOperations(workspace: string) {
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<{ workspace: string; report: Report | null } | null>(null)
  useEffect(() => {
    if (!validWorkspace(workspace)) return
    const controller = new AbortController()
    void load(workspace, controller.signal).then(report => {
      if (!controller.signal.aborted) setResult({ workspace, report })
    }).catch(() => {
      if (!controller.signal.aborted) setResult({ workspace, report: null })
    })
    return () => controller.abort()
  }, [workspace, revision])
  const refresh = useCallback(() => setRevision(value => value + 1), [])
  return { current: result?.workspace === workspace ? result : null, refresh }
}
