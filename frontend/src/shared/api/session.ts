// A late response from a previous login must not clear a newer session.
let generation = 0
export const SESSION_EXPIRED = 'opspilot:session-expired'

export function advanceSession() { generation += 1 }

export async function sessionFetch(input: string, init?: RequestInit): Promise<Response> {
  const started = generation
  const response = await fetch(input, init)
  if (response.status === 401 && started === generation && !init?.signal?.aborted) {
    advanceSession()
    window.dispatchEvent(new Event(SESSION_EXPIRED))
  }
  return response
}
