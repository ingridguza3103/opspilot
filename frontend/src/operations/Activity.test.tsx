import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import Activity from './Activity'
import type { Report } from './operationsApi'

const workspaceId = '12345678-1234-1234-1234-123456789abc'
const request = vi.fn()
const report: Report = {
  events: [
    { id: 1, serviceId: null, origin: 'SYSTEM', type: 'INCIDENT_OPENED', subject: 'Example', detail: 'Confirmed failure', actorName: null, createdAt: '2026-11-30T12:00:00Z' },
    { id: 2, serviceId: null, origin: 'USER', type: 'SERVICE_CREATED', subject: 'Budget', detail: 'Registered', actorName: 'demo', createdAt: '2026-11-30T12:00:00Z' },
    { id: 3, serviceId: null, origin: 'SYSTEM', type: 'INCIDENT_RESOLVED', subject: 'Example', detail: 'Recovered', actorName: null, createdAt: '2026-11-30T12:00:00Z' },
    { id: 4, serviceId: null, origin: 'WEBHOOK', type: 'GITHUB_DEPLOYMENT', subject: 'owner/repo', detail: 'Success', actorName: null, createdAt: '2026-11-30T12:00:00Z' },
    { id: 5, serviceId: null, origin: 'USER', type: 'MONITORING_REQUESTED', subject: 'Manual monitoring', detail: 'One queued', actorName: null, createdAt: '2026-11-30T12:00:00Z' },
  ],
  correlations: [{ incidentId: 'i1', serviceName: 'Example', incidentStatus: 'OPEN', openedAt: '2026-11-30T12:00:00Z', deploymentId: 'd1', deploymentTitle: 'Release', deploymentStatus: 'SUCCESS', source: 'MANUAL', deployedAt: '2026-11-30T11:50:00Z', lagSeconds: 600 }],
}

afterEach(() => { cleanup(); vi.unstubAllGlobals(); request.mockReset() })

it('filters audit history and labels possible deployment correlations', async () => {
  request.mockResolvedValue({ ok: true, json: async () => report })
  vi.stubGlobal('fetch', request)
  render(<Activity workspaceId={workspaceId} />)
  expect(await screen.findByText('Example · incident opened')).toBeInTheDocument()
  expect(screen.getByText('Budget · service created')).toBeInTheDocument()
  expect(screen.getByText(/Timing alone does not establish a cause/)).toBeInTheDocument()
  expect(screen.getByText(/Release · SUCCESS · User-reported/)).toBeInTheDocument()
  fireEvent.change(screen.getByLabelText('Event origin'), { target: { value: 'USER' } })
  expect(screen.queryByText('Example · incident opened')).not.toBeInTheDocument()
  fireEvent.change(screen.getByLabelText('Search activity'), { target: { value: 'missing' } })
  expect(screen.getByText('No matching operational events.')).toBeInTheDocument()
})

it('allows retry after an unavailable response', async () => {
  request.mockResolvedValue({ ok: false })
  vi.stubGlobal('fetch', request)
  render(<Activity workspaceId={workspaceId} />)
  expect(await screen.findByRole('alert')).toHaveTextContent('Unable to load operational activity.')
  request.mockResolvedValue({ ok: true, json: async () => ({ events: [], correlations: [] }) })
  fireEvent.click(screen.getByRole('button', { name: 'Refresh activity' }))
  expect(await screen.findByText('No matching operational events.')).toBeInTheDocument()
  expect(screen.getByText('No matching deployment correlations.')).toBeInTheDocument()
})
