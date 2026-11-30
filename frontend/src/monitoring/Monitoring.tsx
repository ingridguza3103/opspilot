import { useMonitoring } from './monitoringApi'
import './monitoring.css'

const labels: Record<string, string> = {
  UP: 'Healthy', DOWN: 'Unhealthy', PENDING: 'Awaiting first check',
  UNSUPPORTED: 'Not on monitoring allowlist', DISABLED: 'Disabled',
  PAUSED: 'Scheduler disabled', STALE: 'Stale data',
}

export default function Monitoring({ workspaceId }: Readonly<{ workspaceId: string }>) {
  const { current, refresh } = useMonitoring(workspaceId)
  return <section className="dash-card monitoring">
    <div className="registry-heading"><div><h2>Monitoring &amp; analytics</h2><p>HTTP availability and time to response headers over the last 24 hours.</p></div>
      <button className="ops-secondary" onClick={refresh}>Refresh monitoring</button></div>
    {!current && <p>Loading monitoring data…</p>}
    {current?.failed && <p role="alert">Unable to load monitoring data.</p>}
    {current?.report && <>
      {!current.report.schedulerEnabled && <p>Scheduled monitoring is disabled by the operator.</p>}
      {current.report.services.length === 0 && <p>No registered services.</p>}
      <div className="monitoring-grid">{current.report.services.map(service => {
        const uptime = service.checks ? service.successful / service.checks * 100 : null
        return <article className="monitoring-service" key={service.serviceId}>
          <h3>{service.name}</h3><p className={`monitoring-state ${service.state === 'UP' ? 'monitoring-up' : service.state === 'DOWN' ? 'monitoring-down' : ''}`}>{labels[service.state] ?? 'Unknown'}</p>
          <dl><dt>24h successful checks</dt><dd>{uptime === null ? '—' : `${uptime.toFixed(1)}%`}</dd>
            <dt>Samples</dt><dd>{service.successful} / {service.checks}</dd>
            <dt>Mean response time</dt><dd>{service.averageLatencyMs === null ? '—' : `${Math.round(service.averageLatencyMs)} ms`}</dd>
            <dt>Last checked</dt><dd>{service.lastChecked ? new Date(service.lastChecked).toLocaleString() : '—'}</dd></dl>
          {uptime !== null && <progress aria-label={`${service.name} successful checks`} value={uptime} max={100} />}
        </article>
      })}</div>
      <p className="monitoring-note">Checks run approximately every five minutes for approved public endpoints. Results are shared per endpoint; disabled or unsupported services do not trigger probes. Availability is the percentage of successful sampled checks, not continuous uptime.</p>
    </>}
  </section>
}
