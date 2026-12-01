import { useState } from 'react'
import type { FormEvent } from 'react'
import { GitBranch, Link, RefreshCw } from 'lucide-react'
import type { Workspace } from '../auth/authApi'
import { createIntegration, revokeIntegration, useDeployments } from './deploymentApi'
import type { Credential } from './deploymentApi'
import './deployments.css'

export default function IntegrationSettings({ workspace }: Readonly<{ workspace: Workspace }>) {
  const { current, refresh } = useDeployments(workspace.workspaceId)
  const [repository, setRepository] = useState('')
  const [serviceId, setServiceId] = useState('')
  const [credential, setCredential] = useState<Credential | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const writable = workspace.role === 'OWNER' || workspace.role === 'ADMIN'
  const report = current?.report

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setBusy(true); setError(''); setCredential(null)
    try {
      setCredential(await createIntegration(workspace.workspaceId, repository, serviceId))
      refresh()
    } catch (failure) { setError(failure instanceof Error ? failure.message : 'Unable to create integration.') }
    finally { setBusy(false) }
  }

  async function revoke(id: string) {
    setBusy(true); setError(''); setCredential(null)
    try { await revokeIntegration(workspace.workspaceId, id); refresh() }
    catch (failure) { setError(failure instanceof Error ? failure.message : 'Unable to revoke integration.') }
    finally { setBusy(false) }
  }

  return <section className="dash-card deployment-page">
    <div className="deployment-heading"><div><h2>Repository integrations</h2><p>Connect GitHub webhooks to registered services.</p></div><button type="button" className="ops-secondary" onClick={refresh}><RefreshCw aria-hidden="true" /> Refresh integrations</button></div>
    {!current && <p role="status">Loading integrations…</p>}{current && !report && <p role="alert">Unable to load integrations.</p>}
    {report && <>
      {!report.githubEnabled && <p>GitHub integration is disabled. The operator must configure the webhook encryption key.</p>}
      {!report.integrations.length && <p>No connected repositories.</p>}
      <div className="deployment-list">{report.integrations.map(integration => <article className="deployment-record" key={integration.id}>
        <div className="deployment-icon"><GitBranch aria-hidden="true" /></div><div className="deployment-details"><h3>{integration.repository}</h3><p>{integration.serviceName ?? 'Deleted service'} · {integration.active ? 'Enabled' : 'Revoked'}</p><p>{integration.lastReceivedAt ? `Last delivery: ${new Date(integration.lastReceivedAt).toLocaleString()}` : 'No webhook deliveries yet'}</p></div>
        {writable && integration.active && <button type="button" className="ops-secondary" disabled={busy} onClick={() => void revoke(integration.id)}>Revoke</button>}
      </article>)}</div>
      {writable && report.githubEnabled && <><h3>Create or rotate a webhook</h3><p>Creating an existing repository integration rotates its credential immediately. Update the GitHub webhook secret afterward.</p>
        {report.services.length ? <form className="deployment-form" onSubmit={submit}>
          <label>Repository (owner/name)<input required maxLength={200} placeholder="owner/repository" value={repository} onChange={event => setRepository(event.target.value)} /></label>
          <label>Linked service<select required value={serviceId} onChange={event => setServiceId(event.target.value)}><option value="">Select service</option>{report.services.map(service => <option key={service.id} value={service.id}>{service.name}</option>)}</select></label>
          <button type="submit" className="ops-primary" disabled={busy}><Link aria-hidden="true" /> Create / rotate webhook</button>
        </form> : <p>Register a service before creating a repository integration.</p>}</>}
    </>}
    {credential && <div className="deployment-credential"><h3>Webhook created — copy the secret now</h3><p>In the GitHub repository, open Settings → Webhooks → Add webhook. Use JSON and select Workflow runs, Deployments and Deployment statuses. Keep SSL verification enabled. Use a public HTTPS OpsPilot deployment URL, not localhost.</p>
      <label>Payload URL<input readOnly value={`${window.location.origin}/api/v1/webhooks/github/${credential.integrationId}`} /></label>
      <label>Webhook secret<input readOnly value={credential.secret} autoComplete="off" /></label>
      <button type="button" className="ops-secondary" onClick={() => setCredential(null)}>Hide secret</button>
    </div>}
    {error && <p role="alert">{error}</p>}
  </section>
}
