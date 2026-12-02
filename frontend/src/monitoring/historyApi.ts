import { sessionFetch } from '../shared/api/session'
import { useEffect, useState } from 'react'
import { secureRequest, validWorkspace } from '../shared/api/csrf'

export interface Bucket { hour: string; checks: number; successful: number; averageLatencyMs: number | null }
async function load(workspace: string, signal: AbortSignal): Promise<Bucket[]> {
  const response = await sessionFetch('/api/v1/monitoring/history', { ...secureRequest, signal, headers: { 'X-Workspace-Id': workspace } })
  if (!response.ok) throw new Error('Monitoring history unavailable.')
  const data = await response.json() as { buckets: Bucket[] }
  if (!Array.isArray(data.buckets)) throw new Error('Invalid monitoring history.')
  return data.buckets
}

export function useHistory(workspace: string) {
  const [result, setResult] = useState<{ workspace: string; buckets: Bucket[] | null } | null>(null)
  useEffect(() => {
    if (!validWorkspace(workspace)) return
    const controller = new AbortController()
    void load(workspace, controller.signal).then(buckets => {
      if (!controller.signal.aborted) setResult({ workspace, buckets })
    }).catch(() => {
      if (!controller.signal.aborted) setResult({ workspace, buckets: null })
    })
    return () => controller.abort()
  }, [workspace])
  return result?.workspace === workspace ? result : null
}
