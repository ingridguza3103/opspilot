import { Activity, Server } from 'lucide-react'
import { CartesianGrid, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { useHistory } from '../monitoring/historyApi'
import { monitoringLabels } from '../monitoring/monitoringLabels'
import type { Summary } from '../monitoring/monitoringApi'
import { EventList } from '../operations/Activity'
import { useOperations } from '../operations/operationsApi'

export default function OverviewDetails({ workspaceId, services }: Readonly<{ workspaceId: string; services?: Summary[] }>) {
  const history = useHistory(workspaceId)
  const { current: operations } = useOperations(workspaceId)
  const data = (history?.buckets ?? []).map(bucket => ({
    label: new Date(bucket.hour).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
    availability: bucket.checks ? Number((100 * bucket.successful / bucket.checks).toFixed(1)) : null,
    latency: bucket.averageLatencyMs === null ? null : Math.round(bucket.averageLatencyMs),
    checks: bucket.checks,
  }))
  const measured = data.filter(point => point.checks > 0)
  return <>
    <section className="dash-card overview-section"><div className="overview-heading"><h2>Service health</h2><a href="#/services">View services</a></div>
      {!services ? <p>Monitoring data is not available yet.</p> : !services.length ? <p>Register a service to begin monitoring.</p> : <div className="overview-service-list">{services.map(service => <div className="overview-service" key={service.serviceId}><Server aria-hidden="true" /><span>{service.name}</span><span className={`overview-state state-${service.state.toLowerCase()}`}>{monitoringLabels[service.state] ?? 'Unknown'}</span></div>)}</div>}
    </section>
    <section className="dash-card overview-section"><div className="overview-heading"><h2>Monitoring trends</h2><a href="#/analytics">Detailed analytics</a></div><p>24 hourly buckets, scheduled samples only. Repeated endpoint registrations are deduplicated; gaps indicate no measurements.</p>
      {history && !history.buckets ? <p>Monitoring history could not be loaded.</p> : measured.length === 0 ? <p>No scheduled monitoring history yet.</p> : <div className="overview-charts">
        <div className="overview-chart"><h3>Sampled availability (%)</h3><ResponsiveContainer width="100%" height={220}><LineChart data={data}><CartesianGrid stroke="#293548" strokeDasharray="3 3" /><XAxis dataKey="label" minTickGap={20} stroke="#94a3b8" /><YAxis domain={[0, 100]} stroke="#94a3b8" /><Tooltip contentStyle={{ background: '#131e30', borderColor: '#42536b', color: '#e2e8f0' }} /><Line type="linear" dataKey="availability" name="Successful checks (%)" stroke="#38bdf8" strokeWidth={2} dot={{ r: 3 }} connectNulls={false} /></LineChart></ResponsiveContainer></div>
        <div className="overview-chart"><h3>First-attempt response latency (ms)</h3><ResponsiveContainer width="100%" height={220}><LineChart data={data}><CartesianGrid stroke="#293548" strokeDasharray="3 3" /><XAxis dataKey="label" minTickGap={20} stroke="#94a3b8" /><YAxis stroke="#94a3b8" /><Tooltip contentStyle={{ background: '#131e30', borderColor: '#42536b', color: '#e2e8f0' }} /><Line type="linear" dataKey="latency" name="Mean latency (ms)" stroke="#4ade80" strokeWidth={2} dot={{ r: 3 }} connectNulls={false} /></LineChart></ResponsiveContainer></div>
      </div>}
      {measured.length > 0 && <p className="overview-caption">{measured.reduce((sum, point) => sum + point.checks, 0)} scheduled samples across {measured.length} measured hours. Availability is sampled, not continuous uptime.</p>}
    </section>
    <section className="dash-card overview-section"><div className="overview-heading"><h2>Recent operational activity</h2><a href="#/activity">View activity</a></div>
      {operations?.report ? <EventList events={operations.report.events.slice(0, 5)} /> : <p><Activity aria-hidden="true" className="overview-inline-icon" /> Operational activity is not available yet.</p>}
    </section>
  </>
}
