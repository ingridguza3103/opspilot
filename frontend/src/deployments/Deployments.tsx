import { useState } from 'react'
import type { FormEvent } from 'react'
import { AlertTriangle, CheckCircle, GitBranch, RefreshCw, Server } from 'lucide-react'
import type { Workspace } from '../auth/authApi'
import { recordDeployment, useDeployments } from './deploymentApi'
import type { Deployment, ManualInput } from './deploymentApi'
import { useOperations } from '../operations/operationsApi'
import { Correlations } from '../operations/Activity'
import './deployments.css'

function tone(record: Deployment) {
  const status = record.conclusion || record.status
  if (status === 'SUCCESS') return 'success'
  if (['FAILURE', 'ERROR', 'TIMED_OUT', 'CANCELLED'].includes(status)) return 'failure'
  return 'neutral'
}

export default function Deployments({ workspace }: Readonly<{ workspace: Workspace }>) {
  const { current, refresh } = useDeployments(workspace.workspaceId)
  const { current: operations, refresh: refreshOperations } = useOperations(workspace.workspaceId)
  const [filter, setFilter] = useState('ALL')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [draft, setDraft] = useState<ManualInput>({ serviceId: '', title: '', branch: '', commitSha: '', status: 'SUCCESS' })
  const writable = workspace.role === 'OWNER' || workspace.role === 'ADMIN'
  const report = current?.report
  const records = report?.records.filter(record => filter === 'ALL' || record.kind === filter) ?? []

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setBusy(true); setError(''); setNotice('')
    try {
      await recordDeployment(workspace.workspaceId, draft)
      setNotice('Deployment recorded as user-reported.')
      setDraft(previous => ({ ...previous, title: '', branch: '', commitSha: '' }))
      refresh()
      refreshOperations()
    } catch (failure) { setError(failure instanceof Error ? failure.message : 'Unable to record deployment.') }
    finally { setBusy(false) }
  }

  return <><section className="dash-card deployment-page">
    <div className="deployment-heading"><div><h2>Deployments &amp; CI history</h2><p>Track production release events separately from GitHub workflow results.</p></div><button type="button" className="ops-secondary" onClick={() => { refresh(); refreshOperations() }}><RefreshCw aria-hidden="true" /> Refresh</button></div>
    {!current && <p role="status">Loading deployment history…</p>}
    {current && !report && <p role="alert">Unable to load deployment history.</p>}
    {report && <>
      <label className="deployment-filter">Filter event type<select value={filter} onChange={event => setFilter(event.target.value)}><option value="ALL">All events</option><option value="WORKFLOW">CI workflows</option><option value="DEPLOYMENT">Deployments</option></select></label>
      {!records.length && <p>No matching deployment events. Connect a repository in <a href="#/settings">Settings</a> or record a verified release below.</p>}
      <div className="deployment-list">{records.map(record => {
        const style = tone(record)
        return <article className="deployment-record" key={record.id}>
          <div className={`deployment-icon deployment-${style}`}>{style === 'success' ? <CheckCircle aria-hidden="true" /> : style === 'failure' ? <AlertTriangle aria-hidden="true" /> : <GitBranch aria-hidden="true" />}</div>
          <div className="deployment-details"><h3>{record.serviceName} · {record.title}</h3><p>{record.source === 'MANUAL' ? 'User-reported deployment' : record.kind === 'WORKFLOW' ? 'GitHub CI workflow' : 'GitHub deployment event'}{record.repository ? ` · ${record.repository}` : ''}</p><p>{new Date(record.occurredAt).toLocaleString()}{record.branch ? ` · ${record.branch}` : ''}{record.commitSha ? ` · ${record.commitSha.slice(0, 7)}` : ''}{record.environment ? ` · ${record.environment}` : ''}</p></div>
          <span className={`deployment-badge deployment-${style}`}>{record.conclusion || record.status}</span>
        </article>
      })}</div>
      {writable && <><h2>Record a deployment</h2><p>Use this after verifying a release in your hosting provider. Manual records are not automatically verified.</p>
        {report.services.length ? <form className="deployment-form" onSubmit={submit}>
          <label>Service<select required value={draft.serviceId} onChange={event => setDraft({ ...draft, serviceId: event.target.value })}><option value="">Select service</option>{report.services.map(service => <option key={service.id} value={service.id}>{service.name}</option>)}</select></label>
          <label>Release title<input required maxLength={200} value={draft.title} onChange={event => setDraft({ ...draft, title: event.target.value })} /></label>
          <label>Branch (optional)<input maxLength={200} value={draft.branch} onChange={event => setDraft({ ...draft, branch: event.target.value })} /></label>
          <label>Commit SHA (optional)<input maxLength={64} value={draft.commitSha} onChange={event => setDraft({ ...draft, commitSha: event.target.value })} /></label>
          <label>Deployment status<select value={draft.status} onChange={event => setDraft({ ...draft, status: event.target.value as ManualInput['status'] })}><option value="SUCCESS">Successful</option><option value="FAILURE">Failed</option><option value="IN_PROGRESS">In progress</option></select></label>
          <button type="submit" className="ops-primary" disabled={busy}><Server aria-hidden="true" /> Record deployment</button>
        </form> : <p>Register a service before recording deployments.</p>}
      </>}
    </>}
    {error && <p role="alert">{error}</p>}{notice && <p role="status">{notice}</p>}
  </section>{operations?.report && <Correlations correlations={operations.report.correlations} />}</>
}
