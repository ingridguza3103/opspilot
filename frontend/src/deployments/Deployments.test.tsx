import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import type { Workspace } from '../auth/authApi'
import Deployments from './Deployments'
import IntegrationSettings from './IntegrationSettings'
import type { Report } from './deploymentApi'

const workspace: Workspace = { workspaceId: '12345678-1234-1234-1234-123456789abc', name: 'Personal', role: 'OWNER' }
const serviceId = '22345678-1234-1234-1234-123456789abc'
const integrationId = '32345678-1234-1234-1234-123456789abc'
const request = vi.fn()
const report: Report = {
  githubEnabled: true,
  services: [{ id: serviceId, name: 'Example' }],
  integrations: [{ id: integrationId, repository: 'owner/repo', serviceId, serviceName: 'Example', active: true, lastReceivedAt: null }],
  records: [{ id: '1', serviceName: 'Example', source: 'GITHUB', kind: 'WORKFLOW', repository: 'owner/repo', title: 'CI', branch: 'main', commitSha: 'abcdef0', environment: null, status: 'COMPLETED', conclusion: 'SUCCESS', occurredAt: '2026-11-30T12:00:00Z' },
    { id: '2', serviceName: 'Example', source: 'MANUAL', kind: 'DEPLOYMENT', repository: null, title: 'Release', branch: null, commitSha: null, environment: 'production', status: 'FAILURE', conclusion: null, occurredAt: '2026-11-30T12:00:00Z' }],
}

function mockReport(value: Report) {
  request.mockImplementation(async (url: string) => {
    if (url === '/api/v1/auth/csrf') return { ok: true, json: async () => ({ headerName: 'X-CSRF-TOKEN', token: 'test-token' }) }
    if (url === '/api/v1/deployments/integrations') return { ok: true, json: async () => ({ integrationId, secret: 'example-test-value' }) }
    if (url === '/api/v1/operations/summary') return { ok: true, json: async () => ({ events: [], correlations: [] }) }
    if (url === '/api/v1/deployments/summary') return { ok: true, json: async () => value }
    return { ok: true }
  })
  vi.stubGlobal('fetch', request)
}

afterEach(() => { cleanup(); vi.unstubAllGlobals(); request.mockReset() })

it('separates workflow history from deployment records and permits manual records', async () => {
  mockReport(report)
  render(<Deployments workspace={workspace} />)
  expect(await screen.findByText('Example · CI')).toBeInTheDocument()
  expect(screen.getByText('Example · Release')).toBeInTheDocument()
  fireEvent.change(screen.getByLabelText('Filter event type'), { target: { value: 'DEPLOYMENT' } })
  expect(screen.queryByText('Example · CI')).not.toBeInTheDocument()
  fireEvent.change(screen.getByLabelText('Service'), { target: { value: serviceId } })
  fireEvent.change(screen.getByLabelText('Release title'), { target: { value: 'New release' } })
  fireEvent.change(screen.getByLabelText('Branch (optional)'), { target: { value: 'main' } })
  fireEvent.change(screen.getByLabelText('Commit SHA (optional)'), { target: { value: 'abcdef0' } })
  fireEvent.change(screen.getByLabelText('Deployment status'), { target: { value: 'FAILURE' } })
  fireEvent.click(screen.getByRole('button', { name: 'Record deployment' }))
  expect(await screen.findByText('Deployment recorded as user-reported.')).toBeInTheDocument()
  expect(request).toHaveBeenCalledWith('/api/v1/deployments/manual', expect.objectContaining({ method: 'POST' }))
})

it('creates, hides and revokes an integration using fixed URLs', async () => {
  mockReport(report)
  render(<IntegrationSettings workspace={workspace} />)
  expect(await screen.findByText('owner/repo')).toBeInTheDocument()
  fireEvent.change(screen.getByLabelText('Repository (owner/name)'), { target: { value: 'owner/repo' } })
  fireEvent.change(screen.getByLabelText('Linked service'), { target: { value: serviceId } })
  fireEvent.click(screen.getByRole('button', { name: 'Create / rotate webhook' }))
  expect(await screen.findByDisplayValue('example-test-value')).toBeInTheDocument()
  expect(screen.getByLabelText('Payload URL')).toHaveValue(`${window.location.origin}/api/v1/webhooks/github/${integrationId}`)
  fireEvent.click(screen.getByRole('button', { name: 'Hide secret' }))
  expect(screen.queryByDisplayValue('example-test-value')).not.toBeInTheDocument()
  fireEvent.click(screen.getByRole('button', { name: 'Revoke' }))
  await waitFor(() => expect(request).toHaveBeenCalledWith('/api/v1/deployments/integrations/revoke', expect.objectContaining({ method: 'POST' })))
})

it('handles read-only and unconfigured workspaces', async () => {
  mockReport({ ...report, githubEnabled: false, integrations: [], records: [], services: [] })
  const view = render(<IntegrationSettings workspace={{ ...workspace, role: 'VIEWER' }} />)
  expect(await screen.findByText('No connected repositories.')).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Create / rotate webhook' })).not.toBeInTheDocument()
  view.unmount()
  render(<Deployments workspace={{ ...workspace, role: 'VIEWER' }} />)
  expect(await screen.findByText(/No matching deployment events/)).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Record deployment' })).not.toBeInTheDocument()
})
