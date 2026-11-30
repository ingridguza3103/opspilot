import { useEffect, useState, useSyncExternalStore } from 'react'
import { Activity, LayoutDashboard, Server, Bell, AlertTriangle, ChartNoAxesCombined, GitBranch, Sparkles, Settings, Menu, X } from 'lucide-react'
import type { Account, Workspace } from '../auth/authApi'
import Services from '../registry/Services'
import { useServices } from '../registry/serviceApi'
import './dashboard.css'
import Monitoring from '../monitoring/Monitoring'
import { useMonitoring } from '../monitoring/monitoringApi'
import Incidents from '../incidents/Incidents'
import { useIncidents } from '../incidents/incidentApi'

const sections = [
  { id: 'overview', label: 'Overview', icon: LayoutDashboard, description: 'Monitor and manage your infrastructure.' },
  { id: 'services', label: 'Services', icon: Server, description: 'Service registration and configuration will be introduced in the Service Registry feature.' },
  { id: 'incidents', label: 'Incidents', icon: AlertTriangle, description: 'Incident detection and lifecycle management are planned.' },
  { id: 'alerts', label: 'Alerts', icon: Bell, description: 'Alert rules and notifications are planned.' },
  { id: 'analytics', label: 'Analytics', icon: ChartNoAxesCombined, description: 'Availability and latency analytics are planned.' },
  { id: 'deployments', label: 'Deployments', icon: GitBranch, description: 'Deployment tracking is planned.' },
  { id: 'assistant', label: 'AI Assistant', icon: Sparkles, description: 'AI-assisted diagnostics are planned.' },
  { id: 'settings', label: 'Settings', icon: Settings, description: 'Workspace and account settings.' },
] as const

function subscribe(listener: () => void) {
  window.addEventListener('hashchange', listener)
  return () => window.removeEventListener('hashchange', listener)
}

function route() {
  return window.location.hash.slice(2)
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

function PlatformHealth() {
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

  return <section className="dash-card dash-health" aria-label="Platform status">
    <div><h2>Platform status</h2>
      <p role="status">{message}</p>
      {status && <p>API version: {status.version}</p>}
    </div>
    <button className="ops-secondary" onClick={refresh}>Refresh status</button>
  </section>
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

const metrics = ['Registered services', 'Healthy services', 'Active incidents', 'Active alerts']

export default function Dashboard({ account, workspaces, selected, onSelect, onLogout, busy, error }: Readonly<Props>) {
  const current = useSyncExternalStore(subscribe, route)
  const section = sections.find(item => item.id === current) ?? sections[0]
  const [mobileOpen, setMobileOpen] = useState(false)
  const workspace = workspaces.find(item => item.workspaceId === selected)
  const { items: registered } = useServices(section.id === 'overview' && workspace ? workspace.workspaceId : '')
  const { current: monitoring } = useMonitoring(section.id === 'overview' && workspace ? workspace.workspaceId : '')
  const { current: incidentData } = useIncidents(section.id === 'overview' && workspace ? workspace.workspaceId : '')
  const sampled = monitoring?.report?.services.filter(service => ['UP', 'RECOVERED', 'DOWN'].includes(service.state)) ?? []
  const healthy = sampled.filter(service => ['UP', 'RECOVERED'].includes(service.state)).length
  const metricValue = (metric: string) => {
    if (metric === 'Registered services' && registered) return { value: registered.length, label: 'Registered' }
    if (metric === 'Healthy services' && sampled.length > 0) return { value: healthy, label: `Of ${sampled.length} recently checked` }
    if (metric === 'Active incidents' && incidentData?.report) return { value: incidentData.report.activeIncidents, label: 'Open or acknowledged' }
    if (metric === 'Active alerts' && incidentData?.report) return { value: incidentData.report.unreadAlerts, label: 'Unread notifications' }
    return { value: '—', label: 'Not configured' }
  }

  return <div className="ops-shell dash-shell">
    <header className="dash-header">
      <button className="dash-menu" aria-label={mobileOpen ? 'Close navigation' : 'Open navigation'} aria-expanded={mobileOpen} aria-controls="dash-navigation" onClick={() => setMobileOpen(value => !value)}>{mobileOpen ? <X /> : <Menu />}</button>
      <a className="ops-brand" href="#/overview"><Activity aria-hidden="true" /> OpsPilot</a>
      <div className="dash-account"><span>{account.username}</span><button className="ops-secondary" disabled={busy} onClick={onLogout}>Sign out</button></div>
    </header>
    <div className="dash-body">
      <nav id="dash-navigation" aria-label="Main navigation" className={`dash-nav ${mobileOpen ? 'dash-nav-open' : ''}`}>
        <p className="ops-eyebrow">WORKSPACE</p>
        {sections.map(item => <a key={item.id} href={`#/${item.id}`} aria-current={section.id === item.id ? 'page' : undefined} onClick={() => setMobileOpen(false)}><item.icon aria-hidden="true" />{item.label}</a>)}
      </nav>
      <main className="dash-main">
        <div className="dash-context">
          <div><p className="ops-eyebrow">WORKSPACE / {section.label.toUpperCase()}</p><h1>{section.id === 'overview' ? `Welcome, ${account.username}` : section.label}</h1><p>{account.email}</p></div>
          <div className="dash-picker">{workspaces.length ? <><label htmlFor="workspace">Workspace</label><select id="workspace" value={selected} onChange={event => onSelect(event.target.value)}>{workspaces.map(workspace => <option key={workspace.workspaceId} value={workspace.workspaceId}>{workspace.name} — {workspace.role}</option>)}</select></> : <p>No accessible workspaces.</p>}</div>
        </div>
        {error && <p role="alert" className="ops-error">{error}</p>}
        {section.id === 'overview' ? <>
          <h2>Operations overview</h2><p>{section.description}</p>
          <div className="dash-metrics">{metrics.map(metric => <section className="dash-card" key={metric}><h3>{metric}</h3><strong>{metricValue(metric).value}</strong><p>{metricValue(metric).label}</p></section>)}</div>
          <PlatformHealth />
          <section className="dash-card"><h2>Service availability</h2><p>View sampled availability and response times in Analytics.</p><a href="#/analytics">View monitoring analytics</a></section>
        </> : (section.id === 'incidents' || section.id === 'alerts') && workspace ? <Incidents key={`${workspace.workspaceId}-${section.id}`} workspace={workspace} page={section.id} /> : section.id === 'analytics' && workspace ? <Monitoring key={workspace.workspaceId} workspaceId={workspace.workspaceId} /> : section.id === 'services' && workspace ? <Services key={workspace.workspaceId} workspace={workspace} /> : <section className="dash-card"><h2>{section.id === 'settings' ? 'Account and workspace' : `${section.label} — coming soon`}</h2><p>{section.description}</p>{section.id === 'settings' && <p>Signed in as {account.username}. Workspace access is managed by the server.</p>}</section>}
      </main>
    </div>
  </div>
}
