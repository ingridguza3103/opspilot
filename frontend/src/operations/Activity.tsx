import { useState } from 'react'
import { Activity as ActivityIcon, AlertTriangle, CheckCircle, GitBranch, RefreshCw, Server } from 'lucide-react'
import type { OperationalEvent, Correlation } from './operationsApi'
import { useOperations } from './operationsApi'
import './operations.css'

function eventIcon(type: string) {
  if (type === 'INCIDENT_OPENED') return AlertTriangle
  if (type === 'INCIDENT_RESOLVED') return CheckCircle
  if (type.startsWith('GITHUB_') || type.startsWith('DEPLOYMENT_') || type.startsWith('INTEGRATION_')) return GitBranch
  if (type.startsWith('SERVICE_')) return Server
  return ActivityIcon
}

export function EventList({ events }: Readonly<{ events: OperationalEvent[] }>) {
  if (!events.length) return <p>No matching operational events.</p>
  return <div className="activity-list">{events.map(event => {
    const Icon = eventIcon(event.type)
    return <article className="activity-record" key={event.id}><div className={`activity-symbol ${event.type === 'INCIDENT_OPENED' ? 'activity-danger' : event.type === 'INCIDENT_RESOLVED' ? 'activity-success' : ''}`}><Icon aria-hidden="true" /></div>
      <div className="activity-details"><h3>{event.subject} · {event.type.toLowerCase().replaceAll('_', ' ')}</h3><p>{event.detail}</p><p>{event.origin === 'USER' ? event.actorName ?? 'Removed user' : event.origin === 'WEBHOOK' ? 'GitHub webhook' : 'System'} · {new Date(event.createdAt).toLocaleString()}</p></div></article>
  })}</div>
}

export function Correlations({ correlations }: Readonly<{ correlations: Correlation[] }>) {
  return <section className="dash-card activity-page"><h2>Potential deployment correlations</h2><p>Preceding deployment records for the same service, within 24 hours of an incident. Timing alone does not establish a cause.</p>
    {!correlations.length && <p>No matching deployment correlations.</p>}
    {correlations.map(item => <article className="activity-record" key={item.incidentId}><div className="activity-symbol activity-warning"><AlertTriangle aria-hidden="true" /></div><div className="activity-details"><h3>{item.serviceName} · {item.incidentStatus}</h3><p>{item.deploymentTitle} · {item.deploymentStatus} · {item.source === 'MANUAL' ? 'User-reported' : 'GitHub event'}</p><p>Deployment: {new Date(item.deployedAt).toLocaleString()} · Incident opened {Math.round(item.lagSeconds / 60)} min later.</p></div></article>)}
  </section>
}

export default function Activity({ workspaceId }: Readonly<{ workspaceId: string }>) {
  const { current, refresh } = useOperations(workspaceId)
  const [search, setSearch] = useState('')
  const [origin, setOrigin] = useState('ALL')
  const report = current?.report
  const filtered = report?.events.filter(event => (origin === 'ALL' || event.origin === origin) &&
    `${event.subject} ${event.detail} ${event.type} ${event.actorName ?? ''}`.toLowerCase().includes(search.toLowerCase())) ?? []
  return <>
    <section className="dash-card activity-page"><div className="activity-heading"><div><h2>Operational activity</h2><p>Latest 100 workspace events · retained for 90 days.</p></div><button type="button" className="ops-secondary" onClick={refresh}><RefreshCw aria-hidden="true" /> Refresh activity</button></div>
      {!current && <p role="status">Loading operational activity…</p>}{current && !report && <p role="alert">Unable to load operational activity.</p>}
      {report && <><div className="activity-filters"><label>Search activity<input value={search} onChange={event => setSearch(event.target.value)} /></label><label>Event origin<select value={origin} onChange={event => setOrigin(event.target.value)}><option value="ALL">All origins</option><option value="USER">User</option><option value="SYSTEM">System</option><option value="WEBHOOK">Webhook</option></select></label></div><EventList events={filtered} /></>}
    </section>
    {report && <Correlations correlations={report.correlations} />}
  </>
}
