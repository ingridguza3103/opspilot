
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
