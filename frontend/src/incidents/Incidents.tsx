import { useState } from 'react'
import { AlertTriangle, Bell, CheckCircle, Clock, RefreshCw, ShieldCheck, Settings } from 'lucide-react'
import type { Workspace } from '../auth/authApi'
import { changeIncident, useIncidents } from './incidentApi'
import type { Rule, Severity } from './incidentApi'
import './incidents.css'

function RuleEditor({ rule, busy, save }: Readonly<{ rule: Rule; busy: boolean; save: (rule: Rule) => void }>) {
  const [draft, setDraft] = useState(rule)
  return <form className="incident-rule" onSubmit={event => { event.preventDefault(); save(draft) }}>
    <h3><Settings aria-hidden="true" /> {rule.name}</h3>
    <label>Consecutive failures<input type="number" min="1" max="10" required value={draft.threshold} onChange={event => setDraft({ ...draft, threshold: Number(event.target.value) })} /></label>
    <label>Severity<select value={draft.severity} onChange={event => setDraft({ ...draft, severity: event.target.value as Severity })}>{['LOW', 'MEDIUM', 'HIGH', 'CRITICAL'].map(value => <option key={value}>{value}</option>)}</select></label>
    <label><input type="checkbox" checked={draft.enabled} onChange={event => setDraft({ ...draft, enabled: event.target.checked })} /> Rule enabled</label>
    <button type="submit" className="ops-primary" disabled={busy}>Save rule</button>
  </form>
}

export default function Incidents({ workspace, page }: Readonly<{ workspace: Workspace; page: 'incidents' | 'alerts' }>) {
  const { current, refresh } = useIncidents(workspace.workspaceId)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [filter, setFilter] = useState('ALL')
  const writable = workspace.role === 'OWNER' || workspace.role === 'ADMIN'
  async function save(change: Parameters<typeof changeIncident>[1]) {
    setBusy(true)
    setError('')
    try { await changeIncident(workspace.workspaceId, change); refresh() }
    catch { setError('Unable to save changes. Check permissions and refresh.') }
    finally { setBusy(false) }
  }
  const report = current?.report
  const [unreadOnly, setUnreadOnly] = useState(false)
  return <section className="dash-card incident-page">
    <div className="incident-heading"><div><h2>{page === 'incidents' ? 'Incident management' : 'Alert notifications'}</h2><p>{page === 'incidents' ? 'Track detected failures and service recovery.' : 'Workspace-wide notifications and service alert rules.'}</p></div><button type="button" className="ops-secondary" disabled={busy} onClick={refresh}><RefreshCw aria-hidden="true" /> Refresh</button></div>
    {error && <p role="alert" className="ops-error">{error}</p>}
    {!current ? <p role="status">Loading operations…</p> : !report ? <p role="alert">Unable to load incidents and alerts.</p> : page === 'incidents' ? <>
      <div className="incident-stats">
        {['OPEN', 'ACKNOWLEDGED', 'RESOLVED'].map(status => <div className={`incident-stat tone-${status.toLowerCase()}`} key={status}><span>{status}</span><b>{report.incidents.filter(item => item.status === status).length}</b></div>)}
      </div>
      <p>{report.activeIncidents} active incidents · Latest 100 records</p>
      <label>Filter incidents<select value={filter} onChange={event => setFilter(event.target.value)}>{['ALL', 'OPEN', 'ACKNOWLEDGED', 'RESOLVED'].map(value => <option key={value}>{value}</option>)}</select></label>
      {report.incidents.filter(item => filter === 'ALL' || item.status === filter).map(item => <article className="incident-item" key={item.id}>
        <div className="incident-record-head"><span className={`incident-symbol tone-${item.status.toLowerCase()}`}>{item.status === 'RESOLVED' ? <CheckCircle aria-hidden="true" /> : <AlertTriangle aria-hidden="true" />}</span><h3>{item.serviceName}</h3><div className="incident-badges"><span className={`incident-badge tone-${item.status.toLowerCase()}`}>{item.status}</span><span className={`incident-badge tone-${item.severity.toLowerCase()}`}>{item.severity}</span></div></div>
        <div className="incident-times"><p><Clock aria-hidden="true" /> Opened: {new Date(item.openedAt).toLocaleString()}</p>{item.resolvedAt && <p>Resolved: {new Date(item.resolvedAt).toLocaleString()}</p>}</div>
        {writable && <div className="incident-actions">{item.status === 'OPEN' && <button type="button" className="ops-secondary" disabled={busy} onClick={() => void save({ kind: 'transition', incidentId: item.id, action: 'ACKNOWLEDGE' })}>Acknowledge</button>}{item.status !== 'RESOLVED' && <button type="button" className="ops-secondary" disabled={busy} onClick={() => void save({ kind: 'transition', incidentId: item.id, action: 'RESOLVE' })}>Resolve</button>}</div>}
      </article>)}
      {!report.incidents.some(item => filter === 'ALL' || item.status === filter) && <p>No matching incidents.</p>}
    </> : <>
      <div className="incident-toolbar"><p>{report.unreadAlerts} unread alerts · Latest 100 notifications</p><label><input type="checkbox" checked={unreadOnly} onChange={event => setUnreadOnly(event.target.checked)} /> Unread only</label></div>
      {report.alerts.filter(item => !unreadOnly || !item.read).map(item => <article className={`incident-item incident-notification ${item.read ? '' : 'incident-unread'}`} key={item.id}><div className="incident-record-head"><span className={`incident-symbol tone-${item.kind.toLowerCase()}`}>{item.kind === 'RESOLVED' ? <CheckCircle aria-hidden="true" /> : item.kind === 'ACKNOWLEDGED' ? <ShieldCheck aria-hidden="true" /> : <Bell aria-hidden="true" />}</span><div><h3>{item.serviceName} — {item.kind}</h3><p>{new Date(item.createdAt).toLocaleString()} · {item.read ? 'Read' : 'Unread'}</p></div></div>{writable && !item.read && <button type="button" className="ops-secondary" disabled={busy} onClick={() => void save({ kind: 'read', alertId: item.id })}>Mark as read</button>}</article>)}
      {!report.alerts.length && <p>No alerts yet.</p>}
      {unreadOnly && report.alerts.length > 0 && !report.alerts.some(item => !item.read) && <p>No unread notifications.</p>}
      <h2>Alert rules</h2><p>Default: two observed failed checks. Recovery resolves active incidents automatically.</p>
      {report.rules.map(rule => writable ? <RuleEditor key={JSON.stringify(rule)} rule={rule} busy={busy} save={draft => void save({ kind: 'rule', rule: draft })} /> : <article className="incident-item" key={rule.serviceId}><h3><Settings aria-hidden="true" /> {rule.name}</h3><p>{rule.threshold} failures · {rule.severity} · {rule.enabled ? 'Enabled' : 'Disabled'}</p></article>)}
      {!report.rules.length && <p>Register a service to configure alert rules.</p>}
    </>}
  </section>
}
