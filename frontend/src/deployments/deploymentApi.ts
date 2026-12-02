import { sessionFetch } from '../shared/api/session'
import { useCallback, useEffect, useState } from 'react'
import { csrfHeaders, secureRequest, validWorkspace } from '../shared/api/csrf'

export interface Service { id: string; name: string }
export interface Integration { id: string; repository: string; serviceId: string | null; serviceName: string | null; active: boolean; lastReceivedAt: string | null }
export interface Deployment {
  id: string; serviceName: string; source: 'GITHUB' | 'MANUAL'; kind: 'WORKFLOW' | 'DEPLOYMENT';
  repository: string | null; title: string; branch: string | null; commitSha: string | null; environment: string | null;
  status: string; conclusion: string | null; occurredAt: string
}
export interface Report { githubEnabled: boolean; services: Service[]; integrations: Integration[]; records: Deployment[] }
export interface Credential { integrationId: string; secret: string }
export interface ManualInput { serviceId: string; title: string; branch: string; commitSha: string; status: 'IN_PROGRESS' | 'SUCCESS' | 'FAILURE' }

async function load(workspace: string, signal: AbortSignal): Promise<Report> {
  const response = await sessionFetch('/api/v1/deployments/summary', { ...secureRequest, signal, headers: { 'X-Workspace-Id': workspace } })
  if (!response.ok) throw new Error('Deployment data unavailable.')
  const report = await response.json() as Report
  if (!Array.isArray(report.services) || !Array.isArray(report.integrations) || !Array.isArray(report.records)) throw new Error('Invalid deployment data.')
  return report
}

async function options(workspace: string, input: unknown) {
  return { ...secureRequest, method: 'POST', headers: await csrfHeaders(workspace), body: JSON.stringify(input) }
}

export async function createIntegration(workspace: string, repository: string, serviceId: string): Promise<Credential> {
  const response = await sessionFetch('/api/v1/deployments/integrations', await options(workspace, { repository, serviceId }))
  if (!response.ok) throw new Error('Unable to create integration. Check configuration and permissions.')
  return response.json() as Promise<Credential>
}

export async function revokeIntegration(workspace: string, integrationId: string) {
  const response = await sessionFetch('/api/v1/deployments/integrations/revoke', await options(workspace, { integrationId }))
  if (!response.ok) throw new Error('Unable to revoke integration.')
}

export async function recordDeployment(workspace: string, input: ManualInput) {
  const response = await sessionFetch('/api/v1/deployments/manual', await options(workspace, input))
  if (!response.ok) throw new Error('Unable to record deployment. Check details and permissions.')
}

export function useDeployments(workspace: string) {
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
  const current = result?.workspace === workspace ? result : null
  return { current, refresh }
}
