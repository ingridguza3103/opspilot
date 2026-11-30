import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import Incidents from './Incidents'
import type { Workspace } from '../auth/authApi'
import { changeIncident } from './incidentApi'
import type { Report } from './incidentApi'
const workspace: Workspace = { workspaceId: '00000000-0000-4000-8000-000000000001', name: 'Personal', role: 'OWNER' }
const request = vi.fn()
const date = '2026-11-30T12:00:00Z'
const report: Report = { activeIncidents: 1, unreadAlerts: 1, incidents: [{ id: 'i1', serviceName: 'Example', severity: 'HIGH', status: 'OPEN', openedAt: date, resolvedAt: null }], alerts: [{ id: 1, incidentId: 'i1', serviceName: 'Example', kind: 'OPENED', createdAt: date, read: false }, { id: 2, incidentId: 'i1', serviceName: 'Example', kind: 'ACKNOWLEDGED', createdAt: date, read: true }, { id: 3, incidentId: 'i1', serviceName: 'Example', kind: 'RESOLVED', createdAt: date, read: true }], rules: [{ serviceId: 's1', name: 'Example', threshold: 2, severity: 'HIGH', enabled: true }] }
let fail = false
beforeEach(() => {
  fail = false
  request.mockReset()
  request.mockImplementation(async (url: string, options?: RequestInit) => {
    if (url.endsWith('/csrf')) return { ok: true, json: async () => ({ headerName: 'X-CSRF-TOKEN', token: 'token' }) }
    if (options?.method) return { ok: !fail }
    return { ok: !fail, json: async () => report }
  })
  vi.stubGlobal('fetch', request)
})
afterEach(() => { cleanup(); vi.unstubAllGlobals() })
describe('incidents and alerts', () => {
  it('filters and transitions incidents', async () => {
    render(<Incidents workspace={workspace} page="incidents" />)
    await screen.findByText('Example')
    fireEvent.change(screen.getByLabelText('Filter incidents'), { target: { value: 'RESOLVED' } })
    expect(screen.getByText('No matching incidents.')).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText('Filter incidents'), { target: { value: 'ALL' } })
    fireEvent.click(screen.getByRole('button', { name: 'Acknowledge' }))
    await waitFor(() => expect(request).toHaveBeenCalledWith('/api/v1/incidents/transition', expect.objectContaining({ method: 'POST', body: JSON.stringify({ incidentId: 'i1', action: 'ACKNOWLEDGE' }) })))
    await screen.findByRole('button', { name: 'Resolve' })
    fireEvent.click(screen.getByRole('button', { name: 'Resolve' }))
    await waitFor(() => expect(request).toHaveBeenCalledWith('/api/v1/incidents/transition', expect.objectContaining({ body: JSON.stringify({ incidentId: 'i1', action: 'RESOLVE' }) })))
  })
  it('reads alerts and saves rules', async () => {
    render(<Incidents workspace={workspace} page="alerts" />)
    fireEvent.click(await screen.findByRole('button', { name: 'Mark as read' }))
    await waitFor(() => expect(request).toHaveBeenCalledWith('/api/v1/incidents/read', expect.objectContaining({ method: 'POST' })))
    await screen.findByLabelText('Consecutive failures')
    fireEvent.change(screen.getByLabelText('Consecutive failures'), { target: { value: '3' } })
    fireEvent.change(screen.getByLabelText('Severity'), { target: { value: 'LOW' } })
    fireEvent.click(screen.getByLabelText('Rule enabled'))
    fireEvent.click(screen.getByRole('button', { name: 'Save rule' }))
    await waitFor(() => expect(request).toHaveBeenCalledWith('/api/v1/incidents/rule', expect.objectContaining({ method: 'PUT' })))
  })
  it('handles failure and read-only access', async () => {
    fail = true
    render(<Incidents workspace={{ ...workspace, role: 'VIEWER' }} page="alerts" />)
    expect(await screen.findByRole('alert')).toHaveTextContent('Unable to load')
    fail = false
    fireEvent.click(screen.getByRole('button', { name: 'Refresh' }))
    await screen.findByText('Example — OPENED')
    fireEvent.click(screen.getByLabelText('Unread only'))
    expect(screen.getByText('Example — OPENED')).toBeInTheDocument()
    fireEvent.click(screen.getByLabelText('Unread only'))
    expect(screen.queryByRole('button', { name: 'Save rule' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Mark as read' })).not.toBeInTheDocument()
    await expect(changeIncident('..', { kind: 'read', alertId: 1 })).rejects.toThrow('Invalid workspace')
  })
})
