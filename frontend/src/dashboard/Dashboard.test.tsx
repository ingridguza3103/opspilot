
import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from '@testing-library/react'

import {
  afterEach,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from 'vitest'

import type { ComponentProps } from 'react'
import Dashboard from './Dashboard'

const account = {
  userId: 'u1',
  username: 'demo',
  email: 'demo@example.test',
}

const workspace = {
  workspaceId: 'w1',
  name: 'Personal',
  role: 'OWNER',
} as const

const onSelect = vi.fn()
const onLogout = vi.fn()
const request = vi.fn()

beforeEach(() => {
  window.history.replaceState(null, '', '/')

  vi.resetAllMocks()

  request.mockResolvedValue({
    ok: true,
    json: async () => ({
      status: 'UP',
      version: '0.1.1',
    }),
  })

  vi.stubGlobal('fetch', request)
})

afterEach(() => {
  cleanup()

  vi.unstubAllGlobals()

  window.history.replaceState(null, '', '/')
})

function show(
  overrides: Partial<ComponentProps<typeof Dashboard>> = {},
) {
  return render(
    <Dashboard
      account={account}
      workspaces={[workspace]}
      selected="w1"
      onSelect={onSelect}
      onLogout={onLogout}
      busy={false}
      error=""
      {...overrides}
    />,
  )
}

function navigate(hash: string) {
  window.history.replaceState(null, '', hash)

  fireEvent(window, new Event('hashchange'))
}

describe('operations dashboard', () => {
  it('renders actual status, workspace and unconfigured metrics', async () => {
    show({
      workspaces: [
        workspace,
        {
          workspaceId: 'w2',
          name: 'Team',
          role: 'MEMBER',
        },
      ],
    })

    expect(
      screen.getByRole('heading', {
        name: 'Welcome, demo',
      }),
    ).toBeInTheDocument()

    expect(
      screen.getAllByText('Not configured'),
    ).toHaveLength(4)

    expect(
      await screen.findByText('Backend connected'),
    ).toBeInTheDocument()

    expect(
      screen.queryByText('API version: 0.1.1'),
    ).not.toBeInTheDocument()

    fireEvent.change(
      screen.getByLabelText('Workspace'),
      {
        target: {
          value: 'w2',
        },
      },
    )

    expect(onSelect).toHaveBeenCalledWith('w2')

    fireEvent.click(
      screen.getByRole('button', {
        name: 'Sign out',
      }),
    )

    expect(onLogout).toHaveBeenCalledOnce()
  })

  it('supports direct links, navigation changes and mobile menu', async () => {
    window.history.replaceState(
      null,
      '',
      '/#/services',
    )

    show()

    expect(
      screen.getByRole('heading', {
        name: 'Service registry',
      }),
    ).toBeInTheDocument()

    fireEvent.click(
      screen.getByRole('button', {
        name: 'Open navigation',
      }),
    )

    expect(
      screen.getByRole('button', {
        name: 'Close navigation',
      }),
    ).toHaveAttribute('aria-expanded', 'true')

    const settingsLink = screen.getByRole('link', {
      name: 'Settings',
    })

    expect(settingsLink).toHaveAttribute(
      'href',
      '#/settings',
    )

    settingsLink.addEventListener(
      'click',
      event => event.preventDefault(),
      { once: true },
    )

    fireEvent.click(settingsLink)

    navigate('#/settings')

    expect(
      screen.getByRole('heading', {
        name: 'Account and workspace',
      }),
    ).toBeInTheDocument()

    expect(await screen.findByText('API version: 0.1.1')).toBeInTheDocument()

    expect(
      screen.getByRole('link', {
        name: 'Settings',
      }),
    ).toHaveAttribute('aria-current', 'page')

    expect(
      screen.getByRole('button', {
        name: 'Open navigation',
      }),
    ).toHaveAttribute('aria-expanded', 'false')
  })

  it('handles unknown routes and unavailable status, then retries', async () => {
    request.mockResolvedValue({
      ok: false,
    })

    window.history.replaceState(
      null,
      '',
      '/#/unknown',
    )

    show()

    expect(
      screen.getByRole('heading', {
        name: 'Welcome, demo',
      }),
    ).toBeInTheDocument()

    await waitFor(() => {
      expect(
        screen.getByRole('status'),
      ).toHaveTextContent('Backend unavailable')
    })

    request.mockResolvedValue({
      ok: true,
      json: async () => ({
        status: 'DOWN',
        version: '0.1.1',
      }),
    })

    fireEvent.click(
      screen.getByRole('button', {
        name: 'Refresh status',
      }),
    )

    await waitFor(() => {
      expect(
        screen.getByRole('status'),
      ).toHaveTextContent('Backend status: DOWN')
    })

    expect(
      screen.queryByText('API version: 0.1.1'),
    ).not.toBeInTheDocument()

    request.mockResolvedValue({
      ok: true,
      json: async () => ({
        status: 'UP',
        version: '0.1.1',
      }),
    })

    fireEvent.click(
      screen.getByRole('button', {
        name: 'Refresh status',
      }),
    )

    await waitFor(() => {
      expect(
        screen.getByRole('status'),
      ).toHaveTextContent('Backend connected')
    })
  })

  it('routes legacy assistant links to Operational Insights', () => {
    window.history.replaceState(null, '', '/#/assistant')
    show()
    expect(screen.getByRole('heading', { name: 'Operational Insights' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Operational Insights' })).toHaveAttribute('href', '#/insights')
    expect(screen.queryByRole('link', { name: 'AI Assistant' })).not.toBeInTheDocument()
    expect(screen.getByText('Select an accessible workspace to view operational insights.')).toBeInTheDocument()
  })

  it('removes incident content on every route change and mounts only one incident panel on return', async () => {
    const validWorkspace = {
      ...workspace,
      workspaceId: '00000000-0000-4000-8000-000000000001',
    }
    request.mockImplementation(async (url: string) => {
      if (url === '/api/v1/incidents/summary') {
        return {
          ok: true,
          json: async () => ({
            activeIncidents: 0,
            unreadAlerts: 0,
            incidents: [{
              id: 'incident-1',
              serviceName: 'Navigation test service',
              severity: 'HIGH',
              status: 'RESOLVED',
              openedAt: '2026-12-01T10:00:00Z',
              resolvedAt: '2026-12-01T11:00:00Z',
            }],
            alerts: [],
            rules: [],
          }),
        }
      }
      if (url === '/api/v1/status') {
        return { ok: true, json: async () => ({ status: 'UP', version: '0.1.1' }) }
      }
      return { ok: false, status: 503 }
    })
    window.history.replaceState(null, '', '/#/incidents')
    show({ workspaces: [validWorkspace], selected: validWorkspace.workspaceId })
    const destinations = [
      ['overview', 'Operations overview'],
      ['services', 'Service registry'],
      ['alerts', 'Alert notifications'],
      ['analytics', 'Monitoring & analytics'],
      ['deployments', 'Deployments & CI history'],
      ['activity', 'Operational activity'],
      ['insights', 'Current findings'],
      ['settings', 'Account and workspace'],
    ]
    for (const [destination, heading] of destinations) {
      expect(await screen.findByText('Navigation test service')).toBeInTheDocument()
      expect(screen.getAllByRole('heading', { name: 'Incident management' })).toHaveLength(1)
      const previousPanel = screen.getByRole('heading', { name: 'Incident management' })
      const previousPage = previousPanel.closest('.dash-route-content')
      expect(previousPage).not.toBeNull()
      navigate(`#/${destination}`)
      expect(await screen.findByRole('heading', { name: heading })).toBeInTheDocument()
      expect(previousPage).not.toBeInTheDocument()
      expect(previousPanel).not.toBeInTheDocument()
      expect(screen.queryByRole('heading', { name: 'Incident management' })).not.toBeInTheDocument()
      expect(screen.queryByLabelText('Filter incidents')).not.toBeInTheDocument()
      expect(screen.queryByText('Navigation test service')).not.toBeInTheDocument()
      navigate('#/incidents')
    }
    expect(await screen.findByText('Navigation test service')).toBeInTheDocument()
    expect(screen.getAllByRole('heading', { name: 'Incident management' })).toHaveLength(1)
  })

  it('handles empty workspace, error and busy logout', () => {
    show({
      workspaces: [],
      selected: '',
      error: 'Logout failed',
      busy: true,
    })

    expect(
      screen.getByText('No accessible workspaces.'),
    ).toBeInTheDocument()

    expect(
      screen.getByRole('alert'),
    ).toHaveTextContent('Logout failed')

    expect(
      screen.getByRole('button', {
        name: 'Sign out',
      }),
    ).toBeDisabled()
  })
})
