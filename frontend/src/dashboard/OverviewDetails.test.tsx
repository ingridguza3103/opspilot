import { cleanup, render, screen } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import type { ReactNode } from 'react'
import OverviewDetails from './OverviewDetails'

vi.mock('recharts', () => ({
  ResponsiveContainer: ({ children }: { children: ReactNode }) => <div>{children}</div>,
  LineChart: ({ children }: { children: ReactNode }) => <div>{children}</div>,
  CartesianGrid: () => null, Line: () => null, Tooltip: () => null, XAxis: () => null, YAxis: () => null,
}))
const workspaceId = '12345678-1234-1234-1234-123456789abc'
const request = vi.fn()
afterEach(() => { cleanup(); vi.unstubAllGlobals(); request.mockReset() })

it('shows actual service health, scheduled sample counts and audit events', async () => {
  request.mockImplementation(async (url: string) => url === '/api/v1/monitoring/history'
    ? { ok: true, json: async () => ({ buckets: [{ hour: '2026-11-30T12:00:00Z', checks: 2, successful: 1, averageLatencyMs: 120 }, { hour: '2026-11-30T13:00:00Z', checks: 0, successful: 0, averageLatencyMs: null }] }) }
    : { ok: true, json: async () => ({ events: [{ id: 1, serviceId: null, origin: 'SYSTEM', type: 'INCIDENT_RESOLVED', subject: 'Example', detail: 'Recovered', actorName: null, createdAt: '2026-11-30T12:00:00Z' }], correlations: [] }) })
  vi.stubGlobal('fetch', request)
  render(<OverviewDetails workspaceId={workspaceId} services={[{ serviceId: 's1', name: 'Example', state: 'UP', checks: 2, successful: 1, averageLatencyMs: 120, lastChecked: null }]} />)
  expect(screen.getByText('Healthy')).toBeInTheDocument()
  expect(await screen.findByText(/2 scheduled samples across 1 measured hours/)).toBeInTheDocument()
  expect(screen.getByText('Sampled availability (%)')).toBeInTheDocument()
  expect(await screen.findByText('Example · incident resolved')).toBeInTheDocument()
})

it('shows no fabricated trend when history is unavailable', async () => {
  request.mockResolvedValue({ ok: false })
  vi.stubGlobal('fetch', request)
  render(<OverviewDetails workspaceId={workspaceId} services={[]} />)
  expect(await screen.findByText('Monitoring history could not be loaded.')).toBeInTheDocument()
  expect(screen.queryByText('Sampled availability (%)')).not.toBeInTheDocument()
  expect(screen.getByText('Register a service to begin monitoring.')).toBeInTheDocument()
})
