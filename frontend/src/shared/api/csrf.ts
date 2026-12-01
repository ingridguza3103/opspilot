export const secureRequest = {
  mode: 'same-origin', credentials: 'same-origin', redirect: 'error', cache: 'no-store',
} as const

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
export function validWorkspace(workspace: string) {
  return workspace.length === 36 && UUID.test(workspace)
}

export async function csrfHeaders(workspace: string) {
  if (!validWorkspace(workspace)) throw new Error('Invalid workspace.')
  const response = await fetch('/api/v1/auth/csrf', secureRequest)
  if (!response.ok) throw new Error('Unable to obtain security token.')
  const token = await response.json() as { headerName?: string; token?: string }
  if (token.headerName !== 'X-CSRF-TOKEN' || typeof token.token !== 'string' || !token.token) {
    throw new Error('Invalid security token response.')
  }
  return { 'X-CSRF-TOKEN': token.token, 'X-Workspace-Id': workspace, 'Content-Type': 'application/json' }
}
