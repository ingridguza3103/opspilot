import { useEffect, useState } from 'react'
import { Play, RefreshCw } from 'lucide-react'
import { runMonitoring, useMonitoring } from './monitoringApi'
import './monitoring.css'

import { monitoringLabels, failureLabels } from './monitoringLabels'

export default function Monitoring({ workspaceId, writable = false }: Readonly<{ workspaceId: string; writable?: boolean }>) {
  const { current, refresh } = useMonitoring(workspaceId)
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')
  useEffect(() => {
    const timer = window.setInterval(refresh, 5000)
    return () => window.clearInterval(timer)
  }, [refresh])
  async function run(serviceId?: string) {
    setBusy(true)
    setError('')
    setNotice('')
    try {
      const result = await runMonitoring(workspaceId, serviceId)
      setNotice(`${result.queued} checks queued · ${result.unavailable} unavailable (already due, running or rate limited).`)
      refresh()
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Unable to queue checks.')
    } finally { setBusy(false) }
  }
  return <section className="dash-card monitoring">
    <div className="registry-heading"><div><h2>Monitoring &amp; analytics</h2><p>Final check availability and response times over the last 24 hours.</p></div>
      <div className="monitoring-actions"><button type="button" className="ops-secondary" onClick={refresh}><RefreshCw aria-hidden="true" /> Refresh monitoring</button>
      {writable && <button type="button" className="ops-primary" disabled={busy || !current?.report?.schedulerEnabled} onClick={() => void run()}><Play aria-hidden="true" /> Run all checks</button>}</div></div>
    {notice && <p role="status">{notice}</p>}{error && <p role="alert">{error}</p>}
    {!current && <p>Loading monitoring data…</p>}
    {current?.failed && <p role="alert">Unable to load monitoring data.</p>}
    {current?.report && <>
      {!current.report.schedulerEnabled && <p>Scheduled monitoring is disabled by the operator.</p>}
      {current.report.services.length === 0 && <p>No registered services.</p>}
      <div className="monitoring-grid">{current.report.services.map(service => {
        const uptime = service.checks ? service.successful / service.checks * 100 : null
        return <article className="monitoring-service" key={service.serviceId}>
          <h3>{service.name}</h3><p className={`monitoring-state ${['UP', 'RECOVERED'].includes(service.state) ? 'monitoring-up' : service.state === 'DOWN' ? 'monitoring-down' : ''}`}>{monitoringLabels[service.state] ?? 'Unknown'}</p>
          <dl><dt>24h successful checks</dt><dd>{uptime === null ? '—' : `${uptime.toFixed(1)}%`}</dd>
            <dt>Samples</dt><dd>{service.successful} / {service.checks}</dd>
            <dt>Manual samples</dt><dd>{service.manualChecks ?? 0}</dd>
            <dt>First-attempt success rate</dt><dd>{service.checks ? `${((service.successful - (service.recovered ?? 0)) / service.checks * 100).toFixed(1)}%` : '—'}</dd>
            <dt>Mean first-attempt response time</dt><dd>{service.averageLatencyMs === null ? '—' : `${Math.round(service.averageLatencyMs)} ms`}</dd>
            <dt>Delayed recoveries</dt><dd>{service.recovered ?? 0}</dd>
            <dt>Mean recovery duration</dt><dd>{typeof service.averageRecoveryMs !== 'number' ? '—' : `${Math.round(service.averageRecoveryMs / 1000)} s`}</dd>
            {service.state === 'DOWN' && service.lastFailure && <><dt>Last failure</dt><dd>{failureLabels[service.lastFailure] ?? 'Unknown failure'}</dd></>}
            <dt>Last checked</dt><dd>{service.lastChecked ? new Date(service.lastChecked).toLocaleString() : '—'}</dd></dl>
          {uptime !== null && <progress aria-label={`${service.name} successful checks`} value={uptime} max={100} />}
          {writable && <button type="button" className="ops-secondary" disabled={busy || !current.report?.schedulerEnabled || ['DISABLED', 'UNSUPPORTED', 'PAUSED', 'PENDING', 'CHECKING', 'RECOVERING'].includes(service.state)} onClick={() => void run(service.serviceId)}><Play aria-hidden="true" /> Run check now</button>}
        </article>
      })}</div>
      <p className="monitoring-note">Checks run approximately every 60 minutes, with a two-minute retry window for approved public endpoints. Results are shared per endpoint; disabled or unsupported services do not trigger probes. Manual checks share a global five-minute cooldown and two-request allowance per target per 24-hour window. Manual samples do not count toward incidents. Availability is the percentage of successful sampled checks, not continuous uptime.</p>
    </>}
  </section>
}
