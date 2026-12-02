import { useState } from 'react'
import type { FormEvent } from 'react'
import type { Workspace } from '../auth/authApi'
import './services.css'
import MonitoringTargets from './MonitoringTargets'

import { mutate, useServices } from './serviceApi'
import type { ServiceInput, MonitoredService } from './serviceApi'

const empty: ServiceInput = { name: '', endpoint: '', environment: 'PRODUCTION', type: 'HTTP', enabled: true }

export default function Services({ workspace }: Readonly<{ workspace: Workspace }>) {
  const { items, failed, reload } = useServices(workspace.workspaceId)
  const writable = workspace.role === 'OWNER' || workspace.role === 'ADMIN'
  const [form, setForm] = useState<ServiceInput | null>(null)
  const [editing, setEditing] = useState<string | undefined>()
  const [search, setSearch] = useState('')
  const [environment, setEnvironment] = useState('ALL')
  const [type, setType] = useState('ALL')
  const [enabled, setEnabled] = useState('ALL')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [confirm, setConfirm] = useState<string | null>(null)

  function open(service?: MonitoredService) {
    setEditing(service?.id)
    setForm(service ? { name: service.name, endpoint: service.endpoint, environment: service.environment, type: service.type, enabled: service.enabled } : { ...empty })
    setError('')
  }
  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!form || busy || !writable) return
    setBusy(true)
    setError('')
    try {
      await mutate(workspace.workspaceId, editing ? 'PUT' : 'POST', editing, form)
      setForm(null)
      reload()
    } catch (failure) { setError(failure instanceof Error ? failure.message : 'Request failed.') }
    finally { setBusy(false) }
  }
  async function remove(id: string) {
    setBusy(true)
    setError('')
    try { await mutate(workspace.workspaceId, 'DELETE', id); setConfirm(null); reload() }
    catch (failure) { setError(failure instanceof Error ? failure.message : 'Request failed.') }
    finally { setBusy(false) }
  }
  const filtered = (items ?? []).filter(service => `${service.name} ${service.endpoint}`.toLowerCase().includes(search.toLowerCase()) &&
    (environment === 'ALL' || service.environment === environment) && (type === 'ALL' || service.type === type) &&
    (enabled === 'ALL' || service.enabled === (enabled === 'ENABLED')))

  return <section className="dash-card registry">
    <div className="registry-heading"><div><h2>Service registry</h2><p>Configure services for monitoring. View results in Analytics; only approved public endpoints are checked.</p></div>
      {writable && <button className="ops-primary" disabled={busy} onClick={() => open()}>Add service</button>}</div>
    {error && <p role="alert" className="ops-error">{error}</p>}
    {form && <form onSubmit={save} className="registry-form">
      <h3>{editing ? 'Edit service' : 'New service'}</h3>
      <MonitoringTargets workspace={workspace.workspaceId} endpoint={form.endpoint} onSelect={(endpoint, name) => setForm(previous => previous ? { ...previous, endpoint, name: previous.name || name } : previous)} />
      <label htmlFor="service-name">Service name</label><input id="service-name" required maxLength={100} value={form.name} onChange={event => setForm({ ...form, name: event.target.value })} />
      <label htmlFor="service-endpoint">Endpoint URL</label><input id="service-endpoint" type="url" required maxLength={2048} value={form.endpoint} onChange={event => setForm({ ...form, endpoint: event.target.value })} />
      <small>HTTP(S) URL only. Do not include credentials or query parameters.</small>
      <label htmlFor="service-env">Environment</label><select id="service-env" value={form.environment} onChange={event => setForm({ ...form, environment: event.target.value as ServiceInput['environment'] })}>{['PRODUCTION', 'STAGING', 'DEVELOPMENT'].map(value => <option key={value}>{value}</option>)}</select>
      <label htmlFor="service-type">Service type</label><select id="service-type" value={form.type} onChange={event => setForm({ ...form, type: event.target.value as ServiceInput['type'] })}>{['HTTP', 'API', 'WEBSITE'].map(value => <option key={value}>{value}</option>)}</select>
      <label><input type="checkbox" checked={form.enabled} onChange={event => setForm({ ...form, enabled: event.target.checked })} /> Enabled</label>
      <div className="registry-actions"><button className="ops-primary" disabled={busy} type="submit">Save service</button><button className="ops-secondary" disabled={busy} type="button" onClick={() => setForm(null)}>Cancel</button></div>
    </form>}
    <div className="registry-filters">
      <label>Search services<input value={search} onChange={event => setSearch(event.target.value)} /></label>
      <label>Filter environment<select value={environment} onChange={event => setEnvironment(event.target.value)}>{['ALL', 'PRODUCTION', 'STAGING', 'DEVELOPMENT'].map(value => <option key={value}>{value}</option>)}</select></label>
      <label>Filter type<select value={type} onChange={event => setType(event.target.value)}>{['ALL', 'HTTP', 'API', 'WEBSITE'].map(value => <option key={value}>{value}</option>)}</select></label>
      <label>Filter status<select value={enabled} onChange={event => setEnabled(event.target.value)}>{['ALL', 'ENABLED', 'DISABLED'].map(value => <option key={value}>{value}</option>)}</select></label>
    </div>
    {failed ? <><p role="alert">Unable to load services.</p><button className="ops-secondary" onClick={reload}>Retry services</button></> : items === null ? <p role="status">Loading services…</p> : filtered.length === 0 ? <div className="registry-empty"><p>No matching services.</p>{items.length === 0 && <><p>Start with an approved demonstration target to explore scheduled checks, analytics and operational insights.</p>{writable && <button type="button" className="ops-secondary" onClick={() => open()}>Set up your first service</button>}</>}</div> : <div className="registry-table"><table><thead><tr>{['Name', 'Endpoint', 'Environment', 'Type', 'Status', 'Actions'].map(label => <th key={label} scope="col">{label}</th>)}</tr></thead><tbody>{filtered.map(service => <tr key={service.id}><td data-label="Name">{service.name}</td><td data-label="Endpoint">{service.endpoint}</td><td data-label="Environment">{service.environment}</td><td data-label="Type">{service.type}</td><td data-label="Status">{service.enabled ? 'Enabled' : 'Disabled'}</td><td data-label="Actions">{writable && (confirm === service.id ? <><button disabled={busy} onClick={() => void remove(service.id)}>Confirm delete</button><button disabled={busy} onClick={() => setConfirm(null)}>Cancel delete</button></> : <><button disabled={busy} onClick={() => open(service)}>Edit</button><button disabled={busy} onClick={() => setConfirm(service.id)}>Delete</button></>)}</td></tr>)}</tbody></table></div>}
  </section>
}
