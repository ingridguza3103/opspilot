import { useState } from 'react'
import type { FormEvent } from 'react'
import { LockKeyhole, UserRound, Trash2, Building2 } from 'lucide-react'
import type { Account, Workspace } from '../auth/authApi'
import { changeAccount, renameWorkspace } from './settingsApi'
import type { AccountAction } from './settingsApi'
import './settings.css'
import IntegrationSettings from '../deployments/IntegrationSettings'

interface Props {
  account: Account
  workspace?: Workspace
  onSessionEnd?: (message: string) => void
  onWorkspaceRenamed?: (id: string, name: string) => void
}

function PasswordField({ id, label, value, onChange, isNew = false }: Readonly<{
  id: string; label: string; value: string; onChange: (value: string) => void; isNew?: boolean
}>) {
  return <label htmlFor={id}>{label}<input id={id} type="password" autoComplete={isNew ? 'new-password' : 'current-password'} required maxLength={72} minLength={isNew ? 12 : undefined} value={value} onChange={event => onChange(event.target.value)} /></label>
}

function CredentialForm({ kind, email, onSessionEnd }: Readonly<{ kind: AccountAction['kind']; email: string; onSessionEnd?: Props['onSessionEnd'] }>) {
  const [current, setCurrent] = useState('')
  const [value, setValue] = useState(kind === 'email' ? email : '')
  const [confirmation, setConfirmation] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [complete, setComplete] = useState(false)
  const prefix = `settings-${kind}`
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy || complete) return
    setError('')
    if (kind === 'password' && (value !== confirmation || value === current || new TextEncoder().encode(value).length > 72)) {
      setError('Use a different password, with matching confirmation and at most 72 UTF-8 bytes.')
      return
    }
    if (kind === 'delete' && value !== 'DELETE') { setError('Type DELETE to confirm.'); return }
    const action: AccountAction = kind === 'email' ? { kind, email: value, currentPassword: current }
      : kind === 'password' ? { kind, newPassword: value, currentPassword: current }
      : { kind, confirmation: value, currentPassword: current }
    setBusy(true)
    try {
      await changeAccount(action)
      setComplete(true)
      if (kind === 'delete') onSessionEnd?.('Your account has been deleted.')
      else onSessionEnd?.('Account updated. Sign in again with your updated credentials.')
    } catch (failure) { setError(failure instanceof Error ? failure.message : 'Unable to save changes.') }
    finally { setCurrent(''); if (kind !== 'email') setValue(''); setConfirmation(''); setBusy(false) }
  }
  return <form className="settings-form" onSubmit={submit}>
    {kind === 'email' && <label htmlFor={`${prefix}-value`}>Email address<input id={`${prefix}-value`} type="email" autoComplete="email" maxLength={254} required value={value} onChange={event => setValue(event.target.value)} /></label>}
    <PasswordField id={`${prefix}-current`} label="Current password" value={current} onChange={setCurrent} />
    {kind === 'password' && <><PasswordField id={`${prefix}-value`} label="New password" value={value} onChange={setValue} isNew /><PasswordField id={`${prefix}-confirm`} label="Confirm new password" value={confirmation} onChange={setConfirmation} isNew /><small>At least 12 characters and no more than 72 UTF-8 bytes.</small></>}
    {kind === 'delete' && <label htmlFor={`${prefix}-value`}>Type DELETE to confirm<input id={`${prefix}-value`} required pattern="DELETE" autoComplete="off" value={value} onChange={event => setValue(event.target.value)} /></label>}
    {error && <p className="ops-error" role="alert">{error}</p>}
    {complete && <p className="ops-notice" role="status">Completed. Sign in again to continue.</p>}
    <button className={kind === 'delete' ? 'settings-danger' : 'ops-primary'} type="submit" disabled={busy || complete}>{kind === 'email' ? 'Save email' : kind === 'password' ? 'Update password' : 'Permanently delete account'}</button>
  </form>
}

function WorkspaceSettings({ workspace, onWorkspaceRenamed }: Readonly<{ workspace: Workspace; onWorkspaceRenamed?: Props['onWorkspaceRenamed'] }>) {
  const [name, setName] = useState(workspace.name)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy || workspace.role !== 'OWNER' || !name.trim()) return
    setBusy(true); setError(''); setNotice('')
    try { await renameWorkspace(workspace.workspaceId, name.trim()); onWorkspaceRenamed?.(workspace.workspaceId, name.trim()); setNotice('Workspace renamed.') }
    catch (failure) { setError(failure instanceof Error ? failure.message : 'Unable to rename workspace.') }
    finally { setBusy(false) }
  }
  return <section className="dash-card settings-card"><h2><Building2 aria-hidden="true" /> Workspace</h2><p>Your role: {workspace.role}. Only owners can rename a workspace.</p><form className="settings-form" onSubmit={submit}>
    <label htmlFor="settings-workspace-name">Workspace name<input id="settings-workspace-name" required maxLength={100} readOnly={workspace.role !== 'OWNER'} value={name} onChange={event => setName(event.target.value)} /></label>
    {error && <p role="alert" className="ops-error">{error}</p>}{notice && <p role="status" className="ops-notice">{notice}</p>}
    {workspace.role === 'OWNER' && <button className="ops-primary" type="submit" disabled={busy || !name.trim() || name.trim() === workspace.name}>Save workspace name</button>}
  </form></section>
}

export default function AccountSettings({ account, workspace, onSessionEnd, onWorkspaceRenamed }: Readonly<Props>) {
  const [tab, setTab] = useState<'profile' | 'security' | 'workspace' | 'integrations'>('profile')
  return <section className="settings-page" aria-label="Account settings">
    <h2>Account and workspace</h2>
    <div className="settings-tabs" aria-label="Settings sections">{(['profile', 'security', 'workspace', 'integrations'] as const).map(item => <button type="button" className="ops-secondary" key={item} aria-pressed={tab === item} onClick={() => setTab(item)}>{item[0].toUpperCase() + item.slice(1)}</button>)}</div>
    {tab === 'profile' && <section className="dash-card settings-card"><h2><UserRound aria-hidden="true" /> Personal profile</h2><p>Username: <b>{account.username}</b> (fixed account identifier). Changing your email signs you out on all devices.</p><CredentialForm kind="email" email={account.email} onSessionEnd={onSessionEnd} /></section>}
    {tab === 'security' && <><section className="dash-card settings-card"><h2><LockKeyhole aria-hidden="true" /> Change password</h2><p>Changing your password revokes existing sessions. Use your new password to sign in again.</p><CredentialForm kind="password" email={account.email} onSessionEnd={onSessionEnd} /></section><section className="dash-card settings-card settings-delete"><h2><Trash2 aria-hidden="true" /> Delete account</h2><p>This permanently removes your account and personal workspaces, including their services, integrations and insight history. Shared workspace ownership blocks deletion. Minimal usage accounting records, including internal workspace and service identifiers, remain to enforce platform quotas.</p><details><summary>Open account deletion form</summary><CredentialForm kind="delete" email={account.email} onSessionEnd={onSessionEnd} /></details></section></>}
    {tab === 'workspace' && <>{workspace ? <WorkspaceSettings key={workspace.workspaceId} workspace={workspace} onWorkspaceRenamed={onWorkspaceRenamed} /> : <p>No accessible workspace.</p>}<section className="dash-card"><h2>Monitoring policy</h2><p>Hourly checks · 120-second recovery window · 2 manual requests per target per 24-hour quota window.</p><p>Monitoring and AI budgets are operator-managed. Review your usage in <a href="#/insights">Operational Insights</a>.</p></section></>}
    {tab === 'integrations' && (workspace ? <IntegrationSettings key={workspace.workspaceId} workspace={workspace} /> : <p>Select an accessible workspace to manage integrations.</p>)}
  </section>
}
