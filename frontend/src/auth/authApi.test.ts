import { beforeEach, describe, expect, it, vi } from 'vitest'
import { currentAccount, httpStatus, listWorkspaces, registerAccount, signIn, signOut } from './authApi'

const { get, post } = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }))
vi.mock('axios', () => ({ default: { create: () => ({ get, post }), isAxiosError: (error: unknown) => typeof error === 'object' && error !== null && 'isAxiosError' in error } }))

beforeEach(() => {
  vi.resetAllMocks()
  get.mockResolvedValue({ data: { headerName: 'X-CSRF-TOKEN', token: 'test-token' } })
  post.mockResolvedValue({})
})

describe('authentication API', () => {
  it('retrieves account and workspaces', async () => {
    const account = { userId: 'u', username: 'demo', email: 'demo@example.test' }
    get.mockResolvedValueOnce({ data: account }).mockResolvedValueOnce({ data: [] })
    expect(await currentAccount()).toEqual(account)
    expect(await listWorkspaces()).toEqual([])
    expect(get).toHaveBeenCalledWith('/api/v1/auth/me', { signal: undefined })
    expect(get).toHaveBeenCalledWith('/api/v1/workspaces', { signal: undefined })
  })
  it('distinguishes unauthenticated sessions from failures', async () => {
    get.mockRejectedValueOnce({ isAxiosError: true, response: { status: 401 } })
    expect(await currentAccount()).toBeNull()
    const offline = new Error('offline')
    get.mockRejectedValueOnce(offline)
    await expect(currentAccount()).rejects.toBe(offline)
    expect(httpStatus({ isAxiosError: true })).toBeUndefined()
  })
  it('uses a fresh CSRF token for every mutation', async () => {
    const registration = { username: 'demo', email: 'demo@example.test', password: 'ExamplePassword123!' }
    await registerAccount(registration)
    expect(post).toHaveBeenLastCalledWith('/api/v1/auth/register', registration, { headers: { 'X-CSRF-TOKEN': 'test-token' } })
    await signIn('demo', registration.password)
    expect(post).toHaveBeenLastCalledWith('/api/v1/auth/login', new URLSearchParams({ identifier: 'demo', password: registration.password }), { headers: { 'X-CSRF-TOKEN': 'test-token', 'Content-Type': 'application/x-www-form-urlencoded' } })
    await signOut()
    expect(post).toHaveBeenLastCalledWith('/api/v1/auth/logout', null, { headers: { 'X-CSRF-TOKEN': 'test-token' } })
    expect(get).toHaveBeenCalledTimes(3)
  })
})
