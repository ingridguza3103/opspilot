import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import AuthApp from './AuthApp'
import * as api from './authApi'
import { SESSION_EXPIRED } from '../shared/api/session'

vi.mock('./authApi', () => ({
  currentAccount: vi.fn(), listWorkspaces: vi.fn(), registerAccount: vi.fn(),
  signIn: vi.fn(), signOut: vi.fn(), httpStatus: (error: unknown) => error,
}))

const account = { userId: 'u1', username: 'demo', email: 'demo@example.test' }
const workspaces: api.Workspace[] = [
  { workspaceId: 'w1', name: 'Personal', role: 'OWNER' },
  { workspaceId: 'w2', name: 'Team', role: 'MEMBER' },
]

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(api.currentAccount).mockResolvedValue(null)
  vi.mocked(api.listWorkspaces).mockResolvedValue(workspaces)
  vi.mocked(api.signIn).mockResolvedValue(undefined)
  vi.mocked(api.signOut).mockResolvedValue(undefined)
  vi.mocked(api.registerAccount).mockResolvedValue(undefined)
})

async function loginForm() {
  render(<AuthApp />)
  await screen.findByRole('heading', { name: 'Welcome back' })
  fireEvent.change(screen.getByLabelText('Username or email'), { target: { value: 'demo' } })
  fireEvent.change(screen.getByLabelText('Password', { exact: true }), { target: { value: 'ExamplePassword123!' } })
}

async function registrationForm(password = 'ExamplePassword123!', confirmation = password) {
  render(<AuthApp />)
  await screen.findByRole('heading', { name: 'Welcome back' })
  fireEvent.click(screen.getByRole('button', { name: 'Create an account' }))
  fireEvent.change(screen.getByLabelText('Username'), { target: { value: 'demo' } })
  fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'demo@example.test' } })
  fireEvent.change(screen.getByLabelText('Password', { exact: true }), { target: { value: password } })
  fireEvent.change(screen.getByLabelText('Confirm password'), { target: { value: confirmation } })
}

describe('authentication interface', () => {
  it('signs in, selects a workspace and signs out', async () => {
    await loginForm()
    fireEvent.click(screen.getByRole('button', { name: 'Show password' }))
    expect(screen.getByLabelText('Password', { exact: true })).toHaveAttribute('type', 'text')
    fireEvent.click(screen.getByRole('button', { name: 'Hide password' }))
    vi.mocked(api.currentAccount).mockResolvedValue(account)
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }))
    await screen.findByRole('heading', { name: 'Welcome, demo' })
    expect(api.signIn).toHaveBeenCalledWith('demo', 'ExamplePassword123!')
    fireEvent.change(screen.getByLabelText('Workspace'), { target: { value: 'w2' } })
    expect(screen.getByLabelText('Workspace')).toHaveValue('w2')
    fireEvent.click(screen.getByRole('button', { name: 'Sign out' }))
    await screen.findByRole('heading', { name: 'Welcome back' })
    expect(api.signOut).toHaveBeenCalledOnce()
  })

  it.each<[number, string]>([
    [401, 'Incorrect username, email or password.'],
    [429, 'Too many requests. Please try again in a minute.'],
    [403, 'Your security token expired. Please try again.'],
    [500, 'Unable to complete the request. Please try again.'],
  ])('handles login failure %s', async (status, message) => {
    await loginForm()
    vi.mocked(api.signIn).mockRejectedValue(status)
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(message)
  })

  it('registers and returns to sign in', async () => {
    await registrationForm()
    fireEvent.click(screen.getByRole('button', { name: 'Create account' }))
    await screen.findByText('Account created. Sign in to your workspace.')
    expect(api.registerAccount).toHaveBeenCalledWith({ username: 'demo', email: 'demo@example.test', password: 'ExamplePassword123!' })
  })

  it('rejects mismatched passwords', async () => {
    await registrationForm('ExamplePassword123!', 'DifferentPassword123!')
    fireEvent.click(screen.getByRole('button', { name: 'Create account' }))
    expect(screen.getByRole('alert')).toHaveTextContent('Passwords do not match.')
    expect(api.registerAccount).not.toHaveBeenCalled()
    fireEvent.click(screen.getByRole('button', { name: 'Sign in instead' }))
    expect(screen.getByRole('heading', { name: 'Welcome back' })).toBeInTheDocument()
  })

  it('rejects passwords over the byte limit', async () => {
    await registrationForm('x'.repeat(73))
    fireEvent.click(screen.getByRole('button', { name: 'Create account' }))
    expect(screen.getByRole('alert')).toHaveTextContent('Password must be at most 72 UTF-8 bytes.')
    expect(api.registerAccount).not.toHaveBeenCalled()
  })

  it.each<[number, string]>([[409, 'An account with that username or email already exists.'], [400, 'Please check your account details and password requirements.']])('handles registration failure %s', async (status, message) => {
    await registrationForm()
    vi.mocked(api.registerAccount).mockRejectedValue(status)
    fireEvent.click(screen.getByRole('button', { name: 'Create account' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(message)
  })

  it('restores an existing session and handles logout failure', async () => {
    vi.mocked(api.currentAccount).mockResolvedValue(account)
    vi.mocked(api.signOut).mockRejectedValue(500)
    render(<AuthApp />)
    await screen.findByRole('heading', { name: 'Welcome, demo' })
    fireEvent.click(screen.getByRole('button', { name: 'Sign out' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Unable to complete the request.')
  })

  it('clears the authenticated interface when a protected request expires', async () => {
    vi.mocked(api.currentAccount).mockResolvedValue(account)
    render(<AuthApp />)
    await screen.findByRole('heading', { name: 'Welcome, demo' })
    fireEvent(window, new Event(SESSION_EXPIRED))
    expect(await screen.findByText('Your session expired. Please sign in again.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Sign out' })).not.toBeInTheDocument()
  })

  it('returns to sign-in if the session expires while loading workspaces', async () => {
    vi.mocked(api.currentAccount).mockResolvedValue(account)
    vi.mocked(api.listWorkspaces).mockRejectedValue(401)
    render(<AuthApp />)
    expect(await screen.findByRole('heading', { name: 'Welcome back' })).toBeInTheDocument()
  })

  it('shows an empty workspace state', async () => {
    vi.mocked(api.currentAccount).mockResolvedValue(account)
    vi.mocked(api.listWorkspaces).mockResolvedValue([])
    render(<AuthApp />)
    expect(await screen.findByText('No accessible workspaces.')).toBeInTheDocument()
  })

  it('offers retry when session restoration fails', async () => {
    vi.mocked(api.currentAccount).mockRejectedValueOnce(new Error('offline'))
    render(<AuthApp />)
    await screen.findByRole('alert')
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }))
    await waitFor(() => expect(screen.getByRole('heading', { name: 'Welcome back' })).toBeInTheDocument())
  })
})
