import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import Services from './Services'
import { mutate } from './serviceApi'
import type { Workspace } from '../auth/authApi'

const workspace: Workspace = { workspaceId: '11111111-1111-4111-8111-111111111111', name: 'Personal', role: 'OWNER' }
const service = { id: '22222222-2222-4222-8222-222222222222', name: 'Example API', endpoint: 'https://example.test/health', environment: 'PRODUCTION', type: 'API', enabled: true }
const request = vi.fn()
let items = [service]
let fail = false
let conflict = false
let csrfFail = false

beforeEach(() => {
  items = [service]
  fail = false
  conflict = false
  csrfFail = false
  request.mockReset()
  request.mockImplementation(async (url: string, options?: RequestInit) => {
    if (url.endsWith('/csrf')) return { ok: !csrfFail, json: async () => ({ headerName: 'X-CSRF-TOKEN', token: 'token' }) }
    if (options?.method) {
      if (conflict) return { ok: false, status: 409 }
      if (options.method === 'DELETE') items = []
      else items = [{ id: '22222222-2222-4222-8222-222222222222', ...JSON.parse(String(options.body)) }]
      return { ok: true }
    }
    return { ok: !fail, json: async () => items }
  })
  vi.stubGlobal('fetch', request)
})
afterEach(() => { cleanup(); vi.unstubAllGlobals() })

function click(name: string) { fireEvent.click(screen.getByRole('button', { name })) }
function change(label: string, value: string) { fireEvent.change(screen.getByLabelText(label), { target: { value } }) }

describe('service registry', () => {
  it('rejects invalid workspace identifiers without making a request', async () => {
    render(<Services workspace={{ ...workspace, workspaceId: '..' }} />)
    expect(await screen.findByText('Unable to load services.')).toBeInTheDocument()
    expect(request).not.toHaveBeenCalled()
  })

  it.each(['..', '../auth', '%2e%2e', 'https://example.test', '', '11111111-1111-4111-8111-111111111111\n'])(
    'rejects invalid mutation identifier %j before fetching CSRF', async invalid => {
      await expect(mutate(invalid, 'POST')).rejects.toThrow('Invalid service or workspace identifier.')
      await expect(mutate(workspace.workspaceId, 'DELETE', invalid)).rejects.toThrow('Invalid service or workspace identifier.')
      expect(request).not.toHaveBeenCalled()
    },
  )

  it('creates, edits, filters and deletes a service', async () => {
    render(<Services workspace={workspace} />)
    expect(await screen.findByText('Example API')).toBeInTheDocument()
    change('Search services', 'missing')
    expect(screen.getByText('No matching services.')).toBeInTheDocument()
    change('Search services', '')
    change('Filter environment', 'STAGING')
    expect(screen.getByText('No matching services.')).toBeInTheDocument()
    change('Filter environment', 'ALL')
    change('Filter type', 'HTTP')
    expect(screen.getByText('No matching services.')).toBeInTheDocument()
    change('Filter type', 'ALL')
    change('Filter status', 'DISABLED')
    expect(screen.getByText('No matching services.')).toBeInTheDocument()
    change('Filter status', 'ALL')
    click('Add service')
    click('Cancel')
    click('Add service')
    change('Service name', 'New API')
    change('Endpoint URL', 'https://example.test/new')
    change('Environment', 'STAGING')
    change('Service type', 'API')
    fireEvent.click(screen.getByLabelText('Enabled'))
    click('Save service')
    expect(await screen.findByText('New API')).toBeInTheDocument()
    expect(request).toHaveBeenCalledWith('/api/v1/workspaces/11111111-1111-4111-8111-111111111111/services', expect.objectContaining({ method: 'POST', headers: expect.objectContaining({ 'X-CSRF-TOKEN': 'token' }) }))
    click('Edit')
    change('Service name', 'Updated API')
    click('Save service')
    expect(await screen.findByText('Updated API')).toBeInTheDocument()
    click('Delete')
    click('Cancel delete')
    click('Delete')
    click('Confirm delete')
    expect(await screen.findByText('No matching services.')).toBeInTheDocument()
  })

  it('recovers from loading failure and displays write errors', async () => {
    fail = true
    render(<Services workspace={workspace} />)
    expect(await screen.findByText('Unable to load services.')).toBeInTheDocument()
    fail = false
    click('Retry services')
    expect(await screen.findByText('Example API')).toBeInTheDocument()
    click('Edit')
    conflict = true
    click('Save service')
    expect(await screen.findByText('A service with that name already exists.')).toBeInTheDocument()
    csrfFail = true
    click('Save service')
    expect(await screen.findByText('Unable to obtain security token.')).toBeInTheDocument()
    click('Cancel')
    csrfFail = false
    click('Delete')
    click('Confirm delete')
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('A service with that name already exists.'))
  })

  it('does not expose mutations to viewers', async () => {
    render(<Services workspace={{ ...workspace, role: 'VIEWER' }} />)
    expect(await screen.findByText('Example API')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Add service' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Delete' })).not.toBeInTheDocument()
  })
})
