import axios from 'axios'

export interface Account {
  userId: string
  username: string
  email: string
}

export interface Workspace {
  workspaceId: string
  name: string
  role: 'OWNER' | 'ADMIN' | 'MEMBER' | 'VIEWER'
}

export interface Registration {
  username: string
  email: string
  password: string
}

interface CsrfToken {
  headerName: string
  token: string
}

const client = axios.create({ timeout: 15000 })

export function httpStatus(error: unknown): number | undefined {
  return axios.isAxiosError(error) ? error.response?.status : undefined
}

async function csrfHeaders() {
  const { data } = await client.get<CsrfToken>('/api/v1/auth/csrf')
  return { [data.headerName]: data.token }
}

export async function currentAccount(signal?: AbortSignal): Promise<Account | null> {
  try {
    const { data } = await client.get<Account>('/api/v1/auth/me', { signal })
    return data
  } catch (error) {
    if (httpStatus(error) === 401) return null
    throw error
  }
}

export async function listWorkspaces(signal?: AbortSignal): Promise<Workspace[]> {
  const { data } = await client.get<Workspace[]>('/api/v1/workspaces', { signal })
  return data
}

export async function registerAccount(registration: Registration): Promise<void> {
  const headers = await csrfHeaders()
  await client.post('/api/v1/auth/register', registration, { headers })
}

export async function signIn(identifier: string, password: string): Promise<void> {
  const headers = await csrfHeaders()
  const body = new URLSearchParams({ identifier, password })
  await client.post('/api/v1/auth/login', body, {
    headers: { ...headers, 'Content-Type': 'application/x-www-form-urlencoded' },
  })
}

export async function signOut(): Promise<void> {
  const headers = await csrfHeaders()
  await client.post('/api/v1/auth/logout', null, { headers })
}
