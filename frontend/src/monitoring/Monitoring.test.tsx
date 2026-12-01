import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import Monitoring from './Monitoring'

const workspaceId = '12345678-1234-1234-1234-123456789abc'
const request = vi.fn()

afterEach(() => { cleanup(); vi.unstubAllGlobals(); request.mockReset() })

it('shows sampled analytics and uses a fixed request URL', async () => {
  request.mockResolvedValue({ ok: true, json: async () => ({ schedulerEnabled: true, services: [
    { serviceId: 's1', name: 'Example', state: 'RECOVERED', checks: 4, successful: 3, averageLatencyMs: 42, recovered: 1, averageRecoveryMs: 58000, lastChecked: '2026-11-30T12:00:00Z' },
    { serviceId: 's2', name: 'Unknown', state: 'UNSUPPORTED', checks: 0, successful: 0, averageLatencyMs: null, lastChecked: null },
    { serviceId: 's3', name: 'Failure', state: 'DOWN', checks: 1, successful: 0, averageLatencyMs: null, lastChecked: null },
  ] }) })
  vi.stubGlobal('fetch', request)
  render(<Monitoring workspaceId={workspaceId} />)
  expect(await screen.findByText('75.0%')).toBeInTheDocument()
  expect(screen.getByText('42 ms')).toBeInTheDocument()
  expect(screen.getByText('Recovered after retry')).toBeInTheDocument()
  expect(screen.getByText('58 s')).toBeInTheDocument()
  expect(screen.getByText('Not on monitoring allowlist')).toBeInTheDocument()
  expect(screen.getByText('Unhealthy')).toBeInTheDocument()
  expect(request).toHaveBeenCalledWith('/api/v1/monitoring/summary', expect.objectContaining({ headers: { 'X-Workspace-Id': workspaceId }, redirect: 'error' }))
})

it('recovers from failure and shows paused empty data', async () => {
  request.mockResolvedValue({ ok: false })
  vi.stubGlobal('fetch', request)
  render(<Monitoring workspaceId={workspaceId} />)
  expect(await screen.findByRole('alert')).toHaveTextContent('Unable to load monitoring data.')
  request.mockResolvedValue({ ok: true, json: async () => ({ schedulerEnabled: false, services: [] }) })
  fireEvent.click(screen.getByRole('button', { name: 'Refresh monitoring' }))
  expect(await screen.findByText('No registered services.')).toBeInTheDocument()
  expect(screen.getByText('Scheduled monitoring is disabled by the operator.')).toBeInTheDocument()
})

it('does not request data for an invalid workspace', () => {
  vi.stubGlobal('fetch', request)
  render(<Monitoring workspaceId="../auth" />)
  expect(request).not.toHaveBeenCalled()
})

it('queues an authorized manual check with CSRF and a fixed URL', async () => {
  const report = { schedulerEnabled: true, services: [{ serviceId: workspaceId, name: 'Example', state: 'UP', checks: 1, successful: 1, averageLatencyMs: 42, lastChecked: null }] }
  request.mockImplementation(async (url: string) => {
    if (url === '/api/v1/auth/csrf') return { ok: true, json: async () => ({ headerName: 'X-CSRF-TOKEN', token: 'test' }) }
    if (url === '/api/v1/monitoring/run') return { ok: true, json: async () => ({ queued: 1, unavailable: 0 }) }
    return { ok: true, json: async () => report }
  })
  vi.stubGlobal('fetch', request)
  render(<Monitoring workspaceId={workspaceId} writable />)
  fireEvent.click(await screen.findByRole('button', { name: 'Run check now' }))
  expect(await screen.findByRole('status')).toHaveTextContent('1 checks queued')
  expect(request).toHaveBeenCalledWith('/api/v1/monitoring/run', expect.objectContaining({ method: 'POST', body: JSON.stringify({ serviceId: workspaceId }) }))
})
