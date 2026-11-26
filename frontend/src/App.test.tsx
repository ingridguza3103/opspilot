
import {
    act,
    render,
    screen,
} from '@testing-library/react'

import {
    describe,
    expect,
    it,
    vi,
} from 'vitest'

import App from './App'

const mockStatus = {
  application: 'OpsPilot',
  status: 'UP',
  version: '0.1.1',
  timestamp: '2026-11-26T12:00:00Z',
}

describe('OpsPilot application', () => {

  it('renders the application heading', () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(() => new Promise<Response>(() => {})),
    )

    render(<App />)

    expect(
      screen.getByRole('heading', {
        name: 'OpsPilot',
        level: 1,
      }),
    ).toBeInTheDocument()
  })

  it('displays the loading state', () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(() => new Promise<Response>(() => {})),
    )

    render(<App />)

    expect(
      screen.getByText('Connecting to backend...'),
    ).toBeInTheDocument()
  })

  it('displays successful backend connectivity', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        json: async () => mockStatus,
      }),
    )

    render(<App />)

    expect(
      await screen.findByText('Backend connected'),
    ).toBeInTheDocument()

    expect(
      screen.getByText('API version: 0.1.1'),
    ).toBeInTheDocument()
  })

  it('displays the last checked timestamp', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        json: async () => mockStatus,
      }),
    )

    render(<App />)

    const expectedTimestamp = new Date(
      mockStatus.timestamp,
    ).toLocaleString()

    expect(
      await screen.findByText(
        `Last checked: ${expectedTimestamp}`,
      ),
    ).toBeInTheDocument()
  })

  it('displays a degraded backend status', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        json: async () => ({
          ...mockStatus,
          status: 'DEGRADED',
        }),
      }),
    )

    render(<App />)

    expect(
      await screen.findByText('DEGRADED'),
    ).toBeInTheDocument()
  })

  it('handles an unsuccessful HTTP response', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: false,
      }),
    )

    render(<App />)

    expect(
      await screen.findByText('Backend request failed'),
    ).toBeInTheDocument()
  })

  it('handles network failures', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockRejectedValue(
        new Error('Network unavailable'),
      ),
    )

    render(<App />)

    expect(
      await screen.findByText('Network unavailable'),
    ).toBeInTheDocument()
  })

  it('ignores aborted requests', async () => {
    const error = new Error('Request aborted')
    error.name = 'AbortError'

    const fetchMock = vi.fn().mockRejectedValue(error)

    vi.stubGlobal('fetch', fetchMock)

    await act(async () => {
      render(<App />)
    })

    expect(fetchMock).toHaveBeenCalledTimes(1)

    expect(
      screen.queryByText('Request aborted'),
    ).not.toBeInTheDocument()

    expect(
      screen.getByText('Connecting to backend...'),
    ).toBeInTheDocument()
  })

  it('requests the correct API endpoint', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => mockStatus,
    })

    vi.stubGlobal('fetch', fetchMock)

    render(<App />)

    await screen.findByText('Backend connected')

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/status',
      expect.objectContaining({
        signal: expect.any(AbortSignal),
      }),
    )
  })

  it('aborts the request when the component unmounts', () => {
    const fetchMock = vi.fn<typeof fetch>(
      () => new Promise<Response>(() => {}),
    )

    vi.stubGlobal('fetch', fetchMock)

    const { unmount } = render(<App />)

    expect(fetchMock).toHaveBeenCalledTimes(1)

    const options = fetchMock.mock.calls[0][1]
    const signal = options?.signal

    expect(signal?.aborted).toBe(false)

    unmount()

    expect(signal?.aborted).toBe(true)
  })
})
