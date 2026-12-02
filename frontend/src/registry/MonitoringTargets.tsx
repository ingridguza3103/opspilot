import { useEffect, useState } from 'react'
import { secureRequest, validWorkspace } from '../shared/api/csrf'
import { sessionFetch } from '../shared/api/session'

interface Target { code: string; endpoint: string }
const names: Record<string, string> = { OPSPILOT: 'OpsPilot', GITHUB: 'GitHub API', EXAMPLE: 'Example website', BUDGET: 'Budget Assistant', CALORIE: 'Calorie Tracker' }

export default function MonitoringTargets({ workspace, endpoint, onSelect }: Readonly<{
  workspace: string; endpoint: string; onSelect: (endpoint: string, name: string) => void
}>) {
  const [targets, setTargets] = useState<Target[] | null>(null)
  const [failed, setFailed] = useState(false)
  useEffect(() => {
    if (!validWorkspace(workspace)) return
    const controller = new AbortController()
    void sessionFetch('/api/v1/monitoring/targets', { ...secureRequest, signal: controller.signal }).then(async response => {
      if (!response.ok) throw new Error('Targets unavailable')
      const data: unknown = await response.json()
      if (!Array.isArray(data) || !data.every(item => item && typeof item.code === 'string' && typeof item.endpoint === 'string')) throw new Error('Invalid targets')
      if (!controller.signal.aborted) setTargets(data as Target[])
    }).catch(() => { if (!controller.signal.aborted) setFailed(true) })
    return () => controller.abort()
  }, [workspace])
  if (failed) return <p className="registry-target-warning">Approved targets unavailable. Custom registrations may not be actively monitored.</p>
  if (!targets) return <p>Loading approved monitoring targets…</p>
  const match = targets.find(item => item.endpoint === endpoint.trim())
  return <div className="registry-target-picker">
    <label htmlFor="monitoring-example">Choose an approved monitoring target</label>
    <select id="monitoring-example" value={match?.code ?? ''} onChange={event => {
      const target = targets.find(item => item.code === event.target.value)
      if (target) onSelect(target.endpoint, names[target.code] ?? target.code)
    }}><option value="">Custom endpoint / choose a demo target</option>{targets.map(item => <option key={item.code} value={item.code}>{names[item.code] ?? item.code}</option>)}</select>
    {endpoint.trim() && (match ? <small className="registry-target-ok">Approved target. Scheduled checks depend on the enabled service and platform monitoring policy.</small> : <small className="registry-target-warning">Not on the monitoring allowlist. You can register this endpoint, but OpsPilot will not actively probe it.</small>)}
  </div>
}
