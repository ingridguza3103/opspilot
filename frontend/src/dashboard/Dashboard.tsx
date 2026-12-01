import { useEffect, useState, useSyncExternalStore } from 'react'
import { Activity, LayoutDashboard, Server, Bell, AlertTriangle, ChartNoAxesCombined, GitBranch, Sparkles, Settings, Menu, X, History, HeartPulse, RefreshCw } from 'lucide-react'
import type { Account, Workspace } from '../auth/authApi'
import Services from '../registry/Services'
import { useServices } from '../registry/serviceApi'
import './dashboard.css'
import Monitoring from '../monitoring/Monitoring'
import { useMonitoring } from '../monitoring/monitoringApi'
import Incidents from '../incidents/Incidents'
import { useIncidents } from '../incidents/incidentApi'
import Deployments from '../deployments/Deployments'
import IntegrationSettings from '../deployments/IntegrationSettings'
import ActivityPage from '../operations/Activity'
import OverviewDetails from './OverviewDetails'
import OperationalInsights from '../intelligence/OperationalInsights'
import ContextualInsights from '../intelligence/ContextualInsights'
import { validWorkspace } from '../shared/api/csrf'

const sections = [
  { id: 'overview', label: 'Overview', icon: LayoutDashboard, description: 'Monitor and manage your infrastructure.' },
  { id: 'services', label: 'Services', icon: Server, description: 'Service registration and configuration will be introduced in the Service Registry feature.' },
  { id: 'incidents', label: 'Incidents', icon: AlertTriangle, description: 'Incident detection and lifecycle management are planned.' },
  { id: 'alerts', label: 'Alerts', icon: Bell, description: 'Alert rules and notifications are planned.' },
  { id: 'analytics', label: 'Analytics', icon: ChartNoAxesCombined, description: 'Availability and latency analytics are planned.' },
  { id: 'deployments', label: 'Deployments', icon: GitBranch, description: 'Deployment tracking is planned.' },
  { id: 'activity', label: 'Activity', icon: History, description: 'Operational and audit history.' },
  { id: 'insights', label: 'Operational Insights', icon: Sparkles, description: 'Verified findings and optional AI enrichment.' },
  { id: 'settings', label: 'Settings', icon: Settings, description: 'Workspace and account settings.' },
] as const

function subscribe(listener: () => void) {
  window.addEventListener('hashchange', listener)
  return () => window.removeEventListener('hashchange', listener)
}

function route() {
  const hash = window.location.hash.slice(2)
  return hash === 'assistant' ? 'insights' : hash
}

interface PlatformStatus {
  status: string
  version: string
}

async function fetchStatus(signal: AbortSignal): Promise<PlatformStatus> {
  const response = await fetch('/api/v1/status', { signal, cache: 'no-store' })
  if (!response.ok) throw new Error('Status unavailable')
  return response.json() as Promise<PlatformStatus>
}

function PlatformHealth({ showVersion = false }: Readonly<{ showVersion?: boolean }>) {
  const [status, setStatus] = useState<PlatformStatus | null>(null)
  const [failed, setFailed] = useState(false)
  const [revision, setRevision] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    void fetchStatus(controller.signal).then(result => {
      if (!controller.signal.aborted) setStatus(result)
    }).catch(() => {
      if (!controller.signal.aborted) setFailed(true)
    })
    return () => controller.abort()
  }, [revision])

  function refresh() {
    setStatus(null)
    setFailed(false)
    setRevision(value => value + 1)
  }

  let message = 'Checking platform…'
  if (failed) message = 'Backend unavailable'
  else if (status) message = status.status === 'UP' ? 'Backend connected' : `Backend status: ${status.status}`

  return <div className="platform-health" aria-label="Platform status">
    <div><p role="status" className={failed || status?.status === 'DOWN' ? 'platform-offline' : status?.status === 'UP' ? 'platform-online' : ''}><Activity aria-hidden="true" /> {message}</p>
      {showVersion && status && <p>API version: {status.version}</p>}
    </div>
    <button type="button" className="ops-secondary" onClick={refresh}><RefreshCw aria-hidden="true" /> Refresh status</button>
  </div>
}

interface Props {
  account: Account
  workspaces: Workspace[]
  selected: string
  onSelect: (id: string) => void
  onLogout: () => void
  busy: boolean
  error: string
}

const metrics = [{ label: 'Registered services', icon: Server }, { label: 'Healthy services', icon: HeartPulse }, { label: 'Active incidents', icon: AlertTriangle }, { label: 'Unread alerts', icon: Bell }]

export default function Dashboard({ account, workspaces, selected, onSelect, onLogout, busy, error }: Readonly<Props>) {
  const current = useSyncExternalStore(subscribe, route)
  const section = sections.find(item => item.id === current) ?? sections[0]
  const [mobileOpen, setMobileOpen] = useState(false)
  const workspace = workspaces.find(item => item.workspaceId === selected)
  const { items: registered } = useServices(section.id === 'overview' && workspace ? workspace.workspaceId : '')
  const { current: monitoring } = useMonitoring(section.id === 'overview' && workspace ? workspace.workspaceId : '')
  const { current: incidentData, refresh: refreshIncidents } = useIncidents(workspace?.workspaceId ?? '', true)
  const workspaceId = workspace?.workspaceId
  useEffect(() => {
    if (!workspaceId) return
    const timer = window.setInterval(refreshIncidents, 30000)
    return () => window.clearInterval(timer)
  }, [workspaceId, refreshIncidents])
  const sampled = monitoring?.report?.services.filter(service => ['UP', 'RECOVERED', 'DOWN'].includes(service.state)) ?? []
  const healthy = sampled.filter(service => ['UP', 'RECOVERED'].includes(service.state)).length
  const metricValue = (metric: string) => {
    if (metric === 'Registered services' && registered) return { value: registered.length, label: 'Registered' }
    if (metric === 'Healthy services' && sampled.length > 0) return { value: healthy, label: `Of ${sampled.length} recently checked` }
    if (metric === 'Active incidents' && incidentData?.report) return { value: incidentData.report.activeIncidents, label: 'Open or acknowledged' }
    if (metric === 'Unread alerts' && incidentData?.report) return { value: incidentData.report.unreadAlerts, label: 'Unread notifications' }
    return { value: '—', label: 'Not configured' }
  }

  return <div className="ops-shell dash-shell">
    <header className="dash-header">
      <button type="button" className="dash-menu" aria-label={mobileOpen ? 'Close navigation' : 'Open navigation'} aria-expanded={mobileOpen} aria-controls="dash-navigation" onClick={() => setMobileOpen(value => !value)}>{mobileOpen ? <X /> : <Menu />}</button>
      <a className="ops-brand" href="#/overview"><Activity aria-hidden="true" /> OpsPilot</a>
      <div className="dash-account"><span>{account.username}</span><button type="button" className="ops-secondary" disabled={busy} onClick={onLogout}>Sign out</button></div>
    </header>
    <div className="dash-body">
      <nav id="dash-navigation" aria-label="Main navigation" className={`dash-nav ${mobileOpen ? 'dash-nav-open' : ''}`}>
        <p className="ops-eyebrow">WORKSPACE</p>
        {sections.map(item => <a key={item.id} href={`#/${item.id}`} aria-current={section.id === item.id ? 'page' : undefined} onClick={() => setMobileOpen(false)}><item.icon aria-hidden="true" />{item.label}{item.id === 'incidents' && !!incidentData?.report?.activeIncidents && <span className="dash-nav-count" aria-label="Active incidents">{incidentData.report.activeIncidents}</span>}{item.id === 'alerts' && !!incidentData?.report?.unreadAlerts && <span className="dash-nav-count" aria-label="Unread alerts">{incidentData.report.unreadAlerts}</span>}</a>)}
      </nav>
      <main className="dash-main">
        <div className="dash-context">
          <div><p className="ops-eyebrow">WORKSPACE / {section.label.toUpperCase()}</p><h1>{section.id === 'overview' ? `Welcome, ${account.username}` : section.label}</h1><p>{account.email}</p></div>
          <div className="dash-picker">{workspaces.length > 1 ? <><label htmlFor="workspace">Workspace</label><select id="workspace" value={selected} onChange={event => onSelect(event.target.value)}>{workspaces.map(item => <option key={item.workspaceId} value={item.workspaceId}>{item.name} — {item.role}</option>)}</select></> : workspace ? <><span className="ops-eyebrow">Workspace</span><span className="dash-workspace-label">{workspace.name} — {workspace.role}</span></> : <p>No accessible workspaces.</p>}</div>
        </div>
        {error && <p role="alert" className="ops-error">{error}</p>}
        {section.id === 'overview' ? <>
          <div className="overview-title"><div><h2>Operations overview</h2><p>{section.description}</p></div><PlatformHealth /></div>
          <div className="dash-metrics">{metrics.map(metric => <section className="dash-card overview-metric" key={metric.label}><div className="overview-heading"><h3>{metric.label}</h3><metric.icon aria-hidden="true" /></div><strong>{metricValue(metric.label).value}</strong><p>{metricValue(metric.label).label}</p></section>)}</div>
          {workspace && <OverviewDetails key={workspace.workspaceId} workspaceId={workspace.workspaceId} services={monitoring?.report?.services} />}
        </> : (section.id === 'incidents' || section.id === 'alerts') && workspace ? <Incidents key={`${workspace.workspaceId}-${section.id}`} workspace={workspace} page={section.id} /> : section.id === 'analytics' && workspace ? <Monitoring key={workspace.workspaceId} workspaceId={workspace.workspaceId} writable={workspace.role === 'OWNER' || workspace.role === 'ADMIN'} /> : section.id === 'services' && workspace ? <Services key={workspace.workspaceId} workspace={workspace} /> : section.id === 'deployments' && workspace ? <Deployments key={workspace.workspaceId} workspace={workspace} /> : section.id === 'insights' ? (workspace && validWorkspace(workspace.workspaceId) ? <OperationalInsights key={workspace.workspaceId} workspace={workspace.workspaceId} /> : <section className="dash-card"><p>Select an accessible workspace to view operational insights.</p></section>) : section.id === 'activity' && workspace ? <ActivityPage key={workspace.workspaceId} workspaceId={workspace.workspaceId} /> : <section className="dash-card"><h2>{section.id === 'settings' ? 'Account and workspace' : `${section.label} — coming soon`}</h2><p>{section.description}</p>{section.id === 'settings' && <p>Signed in as {account.username}. Workspace access is managed by the server.</p>}</section>}
        {workspace && validWorkspace(workspace.workspaceId) && (section.id === 'overview' || section.id === 'services' || section.id === 'incidents' || section.id === 'deployments') && <ContextualInsights key={`${workspace.workspaceId}-${section.id}`} workspace={workspace.workspaceId} context={section.id} />}
        {section.id === 'settings' && <><section className="dash-card"><h2>Monitoring policy</h2><p>Hourly checks · 120-second recovery window · 2 manual requests per target per 24-hour quota window.</p><p>Monitoring policy is currently operator-managed. Account and workspace administration will be introduced in a later release.</p></section>{workspace && <IntegrationSettings key={workspace.workspaceId} workspace={workspace} />}<section className="dash-card"><h2>About</h2><PlatformHealth showVersion /></section></>}
      </main>
    </div>
  </div>
}
