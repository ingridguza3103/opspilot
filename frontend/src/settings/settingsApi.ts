import { secureRequest, validWorkspace } from '../shared/api/csrf'
import { sessionFetch } from '../shared/api/session'

export type AccountAction = { kind: 'email'; email: string; currentPassword: string }
  | { kind: 'password'; newPassword: string; currentPassword: string }
  | { kind: 'delete'; confirmation: string; currentPassword: string }

async function securityHeaders() {
  const response = await fetch('/api/v1/auth/csrf', secureRequest)
  if (!response.ok) throw new Error('Unable to obtain security token. Retry the request.')
  const value = await response.json() as { headerName?: string; token?: string }
  if (value.headerName !== 'X-CSRF-TOKEN' || typeof value.token !== 'string' || !value.token) {
    throw new Error('Invalid security token response.')
  }
  return { 'X-CSRF-TOKEN': value.token, 'Content-Type': 'application/json' }
}

function check(response: Response, conflict: string) {
  if (response.ok) return
  if (response.status === 409) throw new Error(conflict)
  if (response.status === 403) throw new Error('Current password, permissions or security token rejected. Please check and retry.')
  if (response.status === 429) throw new Error('Too many requests. Try again in a minute.')
  if (response.status === 401) throw new Error('Your session expired. Sign in again.')
  if (response.status === 400) throw new Error('Check the supplied details and try again.')
  throw new Error('Unable to save changes. Please try again.')
}

export async function changeAccount(action: AccountAction) {
  const headers = await securityHeaders()
  const options = { ...secureRequest, method: 'POST', headers }
  if (action.kind === 'email') {
    check(await sessionFetch('/api/v1/account/email', { ...options, body: JSON.stringify({ email: action.email, currentPassword: action.currentPassword }) }), 'This email is already in use.')
  } else if (action.kind === 'password') {
    check(await sessionFetch('/api/v1/account/password', { ...options, body: JSON.stringify({ newPassword: action.newPassword, currentPassword: action.currentPassword }) }), 'Unable to change password.')
  } else {
    check(await sessionFetch('/api/v1/account/delete', { ...options, body: JSON.stringify({ confirmation: action.confirmation, currentPassword: action.currentPassword }) }), 'Account deletion is blocked because you own a shared workspace.')
  }
}

export async function renameWorkspace(workspace: string, name: string) {
  if (!validWorkspace(workspace)) throw new Error('Invalid workspace.')
  const headers = await securityHeaders()
  check(await sessionFetch('/api/v1/workspaces/name', {
    ...secureRequest, method: 'PUT', headers: { ...headers, 'X-Workspace-Id': workspace }, body: JSON.stringify({ name }),
  }), 'Unable to rename this workspace.')
}
