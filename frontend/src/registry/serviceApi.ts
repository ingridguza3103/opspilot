import { sessionFetch } from '../shared/api/session'

import { useEffect, useState } from 'react'

export interface ServiceInput {
  name: string
  endpoint: string
  environment: 'PRODUCTION' | 'STAGING' | 'DEVELOPMENT'
  type: 'HTTP' | 'API' | 'WEBSITE'
  enabled: boolean
}

export interface MonitoredService extends ServiceInput {
  id: string
}

const UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

const WORKSPACES_API = '/api/v1/workspaces/'
const CSRF_API = '/api/v1/auth/csrf'

function safeId(id: string): string {
  if (
    typeof id !== 'string' ||
    id.length !== 36 ||
    !UUID_PATTERN.test(id)
  ) {
    throw new Error(
      'Invalid service or workspace identifier.',
    )
  }

  return id.toLowerCase()
}

function path(
  workspaceId: string,
  serviceId?: string,
): string {
  const workspace = safeId(workspaceId)

  const service =
    serviceId === undefined
      ? ''
      : `/${safeId(serviceId)}`

  const url = new URL(
    WORKSPACES_API,
    window.location.origin,
  )

  const expectedPath =
    `${WORKSPACES_API}${workspace}/services${service}`

  url.pathname = expectedPath

  if (
    url.origin !== window.location.origin ||
    !url.pathname.startsWith(WORKSPACES_API) ||
    url.pathname !== expectedPath
  ) {
    throw new Error('Invalid service request URL.')
  }

  return url.pathname
}

async function list(
  workspaceId: string,
  signal: AbortSignal,
): Promise<MonitoredService[]> {
  const response = await sessionFetch(path(workspaceId), {
    signal,
    cache: 'no-store',
    mode: 'same-origin',
    credentials: 'same-origin',
    redirect: 'error',
  })

  if (!response.ok) {
    throw new Error('Unable to load services.')
  }

  const data: unknown = await response.json()

  if (!Array.isArray(data)) {
    throw new Error('Invalid service response.')
  }

  return data as MonitoredService[]
}

export async function mutate(
  workspaceId: string,
  method: 'POST' | 'PUT' | 'DELETE',
  id?: string,
  input?: ServiceInput,
) {
  const url = path(workspaceId, id)

  const csrf = await fetch(CSRF_API, {
    cache: 'no-store',
    mode: 'same-origin',
    credentials: 'same-origin',
    redirect: 'error',
  })

  if (!csrf.ok) {
    throw new Error('Unable to obtain security token.')
  }

  const token = await csrf.json() as {
    headerName: string
    token: string
  }

  const response = await sessionFetch(url, {
    method,
    mode: 'same-origin',
    credentials: 'same-origin',
    redirect: 'error',
    headers: {
      [token.headerName]: token.token,
      'Content-Type': 'application/json',
    },
    body: input ? JSON.stringify(input) : undefined,
  })

  if (!response.ok) {
    throw new Error(
      response.status === 409
        ? 'A service with that name already exists.'
        : 'Unable to save changes. Check permissions and service details.',
    )
  }
}

export function useServices(workspaceId: string) {
  const [revision, setRevision] = useState(0)

  const [result, setResult] = useState<{
    workspaceId: string
    revision: number
    items: MonitoredService[] | null
    failed: boolean
  } | null>(null)

  useEffect(() => {
    if (!workspaceId) return

    const controller = new AbortController()

    void list(workspaceId, controller.signal)
      .then(items => {
        if (!controller.signal.aborted) {
          setResult({
            workspaceId,
            revision,
            items,
            failed: false,
          })
        }
      })
      .catch(() => {
        if (!controller.signal.aborted) {
          setResult({
            workspaceId,
            revision,
            items: null,
            failed: true,
          })
        }
      })

    return () => controller.abort()
  }, [workspaceId, revision])

  const current =
    result?.workspaceId === workspaceId &&
    result.revision === revision
      ? result
      : null

  return {
    items: current?.items ?? null,
    failed: current?.failed ?? false,
    reload: () => setRevision(value => value + 1),
  }
}
