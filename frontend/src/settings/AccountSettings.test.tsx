import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import AccountSettings from './AccountSettings'
import { changeAccount, renameWorkspace } from './settingsApi'
import { advanceSession, SESSION_EXPIRED, sessionFetch } from '../shared/api/session'

const account = { userId: 'u1', username: 'demo', email: 'demo@example.test' }
const workspace = { workspaceId: '11111111-1111-4111-8111-111111111111', name: 'Personal', role: 'OWNER' } as const
const request = vi.fn()
const onSessionEnd = vi.fn()
const onWorkspaceRenamed = vi.fn()
function respond(status: number) { return { ok: status >= 200 && status < 300, status, json: async () => ({ headerName: 'X-CSRF-TOKEN', token: 'test' }) } }
beforeEach(() => {
  request.mockReset(); onSessionEnd.mockReset(); onWorkspaceRenamed.mockReset()
  request.mockImplementation(async (url: string) => respond(url.endsWith('/csrf') ? 200 : 204))
  vi.stubGlobal('fetch', request)
})
afterEach(() => { cleanup(); vi.unstubAllGlobals() })
function show(role: 'OWNER' | 'VIEWER' = 'OWNER') {
  render(<AccountSettings account={account} workspace={{ ...workspace, role }} onSessionEnd={onSessionEnd} onWorkspaceRenamed={onWorkspaceRenamed} />)
}
function change(label: string, value: string) { fireEvent.change(screen.getByLabelText(label, { exact: true }), { target: { value } }) }

describe('account settings', () => {
  it('updates email using current password and signs out after success', async () => {
    show()
    change('Email address', 'new@example.test'); change('Current password', 'ExamplePassword123!')
    fireEvent.click(screen.getByRole('button', { name: 'Save email' }))
    expect(await screen.findByText('Completed. Sign in again to continue.')).toBeInTheDocument()
    expect(onSessionEnd).toHaveBeenCalledWith('Account updated. Sign in again with your updated credentials.')
    expect(request).toHaveBeenCalledWith('/api/v1/account/email', expect.objectContaining({ method: 'POST', redirect: 'error', body: JSON.stringify({ email: 'new@example.test', currentPassword: 'ExamplePassword123!' }), headers: expect.objectContaining({ 'X-CSRF-TOKEN': 'test' }) }))
  })
  it('rejects mismatched passwords, then submits a matching replacement', async () => {
    show(); fireEvent.click(screen.getByRole('button', { name: 'Security' }))
    const form = within(screen.getByRole('heading', { name: 'Change password' }).closest('section')!)
    fireEvent.change(form.getByLabelText('Current password'), { target: { value: 'ExamplePassword123!' } })
    fireEvent.change(form.getByLabelText('New password', { exact: true }), { target: { value: 'ChangedPassword123!' } })
    fireEvent.change(form.getByLabelText('Confirm new password'), { target: { value: 'DifferentPassword123!' } })
    fireEvent.click(form.getByRole('button', { name: 'Update password' }))
    expect(form.getByRole('alert')).toHaveTextContent('matching confirmation')
    expect(request).not.toHaveBeenCalled()
    fireEvent.change(form.getByLabelText('Confirm new password'), { target: { value: 'ChangedPassword123!' } })
    fireEvent.click(form.getByRole('button', { name: 'Update password' }))
    expect(await form.findByText('Completed. Sign in again to continue.')).toBeInTheDocument()
    expect(request).toHaveBeenCalledWith('/api/v1/account/password', expect.objectContaining({ body: JSON.stringify({ newPassword: 'ChangedPassword123!', currentPassword: 'ExamplePassword123!' }) }))
  })
  it('requires explicit deletion confirmation and reports shared workspace conflicts', async () => {
    show(); fireEvent.click(screen.getByRole('button', { name: 'Security' }))
    fireEvent.click(screen.getByText('Open account deletion form'))
    const form = within(screen.getByRole('heading', { name: 'Delete account' }).closest('section')!)
    fireEvent.change(form.getByLabelText('Current password'), { target: { value: 'ExamplePassword123!' } })
    fireEvent.change(form.getByLabelText('Type DELETE to confirm'), { target: { value: 'DELETE' } })
    request.mockImplementation(async (url: string) => respond(url.endsWith('/csrf') ? 200 : 409))
    fireEvent.click(form.getByRole('button', { name: 'Permanently delete account' }))
    expect(await form.findByRole('alert')).toHaveTextContent('shared workspace')
    expect(onSessionEnd).not.toHaveBeenCalled()
    expect(form.getByLabelText('Current password')).toHaveValue('')
    request.mockImplementation(async (url: string) => respond(url.endsWith('/csrf') ? 200 : 204))
    fireEvent.change(form.getByLabelText('Current password'), { target: { value: 'ExamplePassword123!' } })
    fireEvent.change(form.getByLabelText('Type DELETE to confirm'), { target: { value: 'DELETE' } })
    fireEvent.click(form.getByRole('button', { name: 'Permanently delete account' }))
    expect(await form.findByText('Completed. Sign in again to continue.')).toBeInTheDocument()
    expect(onSessionEnd).toHaveBeenCalledWith('Your account has been deleted.')
  })
  it('renames an owned workspace and notifies the dashboard', async () => {
    show(); fireEvent.click(screen.getByRole('button', { name: 'Workspace' }))
    change('Workspace name', 'My operations'); fireEvent.click(screen.getByRole('button', { name: 'Save workspace name' }))
    expect(await screen.findByText('Workspace renamed.')).toBeInTheDocument()
    expect(onWorkspaceRenamed).toHaveBeenCalledWith(workspace.workspaceId, 'My operations')
    expect(request).toHaveBeenCalledWith('/api/v1/workspaces/name', expect.objectContaining({ method: 'PUT', headers: expect.objectContaining({ 'X-Workspace-Id': workspace.workspaceId }) }))
  })
  it('does not expose workspace renaming to viewers', () => {
    show('VIEWER'); fireEvent.click(screen.getByRole('button', { name: 'Workspace' }))
    expect(screen.getByLabelText('Workspace name')).toHaveAttribute('readonly')
    expect(screen.queryByRole('button', { name: 'Save workspace name' })).not.toBeInTheDocument()
  })
  it('keeps form errors visible without ending the session', async () => {
    show()
    change('Email address', 'taken@example.test'); change('Current password', 'ExamplePassword123!')
    request.mockImplementation(async (url: string) => respond(url.endsWith('/csrf') ? 200 : 409))
    fireEvent.click(screen.getByRole('button', { name: 'Save email' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('already in use')
    expect(onSessionEnd).not.toHaveBeenCalled()
    expect(screen.getByLabelText('Current password')).toHaveValue('')
  })
  it('handles workspace rename failure and keeps the selected name unchanged', async () => {
    show(); fireEvent.click(screen.getByRole('button', { name: 'Workspace' }))
    change('Workspace name', 'New name')
    request.mockImplementation(async (url: string) => respond(url.endsWith('/csrf') ? 200 : 403))
    fireEvent.click(screen.getByRole('button', { name: 'Save workspace name' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('permissions')
    expect(onWorkspaceRenamed).not.toHaveBeenCalled()
  })
  it('organizes integrations separately and handles no selected workspace', () => {
    render(<AccountSettings account={account} />)
    fireEvent.click(screen.getByRole('button', { name: 'Workspace' }))
    expect(screen.getByText('No accessible workspace.')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Integrations' }))
    expect(screen.getByText('Select an accessible workspace to manage integrations.')).toBeInTheDocument()
  })
  it.each([[400, 'Check the supplied details'], [403, 'Current password'], [429, 'Too many requests'], [500, 'Unable to save changes']])('reports server failure %s', async (status, message) => {
    request.mockImplementation(async (url: string) => respond(url.endsWith('/csrf') ? 200 : Number(status)))
    await expect(changeAccount({ kind: 'email', email: account.email, currentPassword: 'password' })).rejects.toThrow(String(message))
  })
  it('rejects malformed security tokens and invalid workspace IDs', async () => {
    await expect(renameWorkspace('../auth', 'name')).rejects.toThrow('Invalid workspace')
    expect(request).not.toHaveBeenCalled()
    request.mockResolvedValueOnce({ ...respond(200), json: async () => ({ headerName: 'invalid' }) })
    await expect(changeAccount({ kind: 'email', email: account.email, currentPassword: 'password' })).rejects.toThrow('Invalid security token')
    request.mockResolvedValueOnce(respond(500))
    await expect(renameWorkspace(workspace.workspaceId, 'Name')).rejects.toThrow('Unable to obtain security token')
  })
  it('returns to sign-in on an unauthorized protected request, but ignores obsolete responses', async () => {
    const listener = vi.fn()
    window.addEventListener(SESSION_EXPIRED, listener)
    try {
      request.mockResolvedValueOnce(respond(401))
      await expect(changeAccount({ kind: 'email', email: account.email, currentPassword: 'password' })).rejects.toThrow('Unable to obtain security token')
      request.mockImplementation(async (url: string) => respond(url.endsWith('/csrf') ? 200 : 401))
      await expect(changeAccount({ kind: 'email', email: account.email, currentPassword: 'password' })).rejects.toThrow('session expired')
      expect(listener).toHaveBeenCalledOnce()
      let finish: (value: Response) => void = () => undefined
      request.mockReturnValueOnce(new Promise<Response>(resolve => { finish = resolve }))
      const old = sessionFetch('/api/v1/monitoring/summary')
      advanceSession(); finish(respond(401) as Response)
      await old
      expect(listener).toHaveBeenCalledOnce()
      const controller = new AbortController(); controller.abort()
      await sessionFetch('/api/v1/monitoring/summary', { signal: controller.signal })
      expect(listener).toHaveBeenCalledOnce()
    } finally { window.removeEventListener(SESSION_EXPIRED, listener) }
  })
})
