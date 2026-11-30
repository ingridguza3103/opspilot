
import {
  Activity,
  Eye,
  EyeOff,
  LockKeyhole,
  Server,
  ShieldCheck,
} from 'lucide-react'
import type { FormEvent } from 'react'
import { useEffect, useState } from 'react'

import {
  currentAccount,
  httpStatus,
  listWorkspaces,
  registerAccount,
  signIn,
  signOut,
} from './authApi'

import './auth.css'
import type { Account, Workspace } from './authApi'

async function loadSession(signal: AbortSignal) {
  const account = await currentAccount(signal)

  const workspaces = account
    ? await listWorkspaces(signal)
    : []

  return {
    account,
    workspaces,
  }
}

function errorMessage(
  error: unknown,
  mode: 'login' | 'register' | 'logout',
) {
  const status = httpStatus(error)

  if (status === 429) {
    return 'Too many requests. Please try again in a minute.'
  }

  if (status === 409) {
    return 'An account with that username or email already exists.'
  }

  if (status === 400) {
    return 'Please check your account details and password requirements.'
  }

  if (status === 403) {
    return 'Your security token expired. Please try again.'
  }

  if (status === 401 && mode === 'login') {
    return 'Incorrect username, email or password.'
  }

  return 'Unable to complete the request. Please try again.'
}

export default function AuthApp() {
  const [account, setAccount] = useState<Account | null>(null)
  const [workspaces, setWorkspaces] = useState<Workspace[]>([])
  const [selected, setSelected] = useState('')

  const [loading, setLoading] = useState(true)
  const [loadFailed, setLoadFailed] = useState(false)
  const [sessionRevision, setSessionRevision] = useState(0)

  const [busy, setBusy] = useState(false)
  const [mode, setMode] = useState<'login' | 'register'>('login')

  const [identifier, setIdentifier] = useState('')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [confirmation, setConfirmation] = useState('')
  const [visible, setVisible] = useState(false)

  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')

  useEffect(() => {
    const controller = new AbortController()

    void loadSession(controller.signal)
      .then(result => {
        if (controller.signal.aborted) return

        setAccount(result.account)
        setWorkspaces(result.workspaces)
        setSelected(result.workspaces[0]?.workspaceId ?? '')
        setLoadFailed(false)
        setLoading(false)
      })
      .catch(() => {
        if (controller.signal.aborted) return

        setAccount(null)
        setWorkspaces([])
        setSelected('')
        setLoadFailed(true)
        setLoading(false)
      })

    return () => controller.abort()
  }, [sessionRevision])

  function reloadSession() {
    setLoading(true)
    setLoadFailed(false)
    setSessionRevision(previous => previous + 1)
  }

  function changeMode(next: 'login' | 'register') {
    setMode(next)
    setPassword('')
    setConfirmation('')
    setVisible(false)
    setError('')
    setNotice('')
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()

    if (busy) return

    setError('')
    setNotice('')

    if (mode === 'register') {
      if (password !== confirmation) {
        setError('Passwords do not match.')
        return
      }

      if (new TextEncoder().encode(password).length > 72) {
        setError('Password must be at most 72 UTF-8 bytes.')
        return
      }
    }

    setBusy(true)

    try {
      if (mode === 'register') {
        await registerAccount({
          username: identifier,
          email,
          password,
        })

        changeMode('login')

        setNotice(
          'Account created. Sign in to your workspace.',
        )
      } else {
        await signIn(identifier, password)

        setPassword('')
        setVisible(false)

        reloadSession()
      }
    } catch (failure) {
      setError(errorMessage(failure, mode))
    } finally {
      setBusy(false)
    }
  }

  async function logout() {
    setBusy(true)
    setError('')

    try {
      await signOut()

      setAccount(null)
      setWorkspaces([])
      setSelected('')
      setIdentifier('')

      changeMode('login')
    } catch (failure) {
      setError(errorMessage(failure, 'logout'))
    } finally {
      setBusy(false)
    }
  }

  const brand = (
    <span className="ops-brand">
      <Activity aria-hidden="true" />
      OpsPilot
    </span>
  )

  if (loading || loadFailed) {
    return (
      <main className="ops-shell ops-center">
        {brand}

        {loading ? (
          <p role="status">
            Checking your session…
          </p>
        ) : (
          <>
            <p role="alert">
              Unable to load your session. Check your connection.
            </p>

            <button
              className="ops-primary"
              onClick={reloadSession}
            >
              Try again
            </button>
          </>
        )}
      </main>
    )
  }

  if (account) {
    return (
      <main className="ops-shell ops-dashboard">
        <header className="ops-topbar">
          {brand}

          <button
            className="ops-secondary"
            disabled={busy}
            onClick={() => void logout()}
          >
            Sign out
          </button>
        </header>

        <section className="ops-panel ops-workspace">
          <p className="ops-eyebrow">
            WORKSPACE OVERVIEW
          </p>

          <h1>Welcome, {account.username}</h1>

          <p>{account.email}</p>

          {error && (
            <p role="alert" className="ops-error">
              {error}
            </p>
          )}

          {workspaces.length ? (
            <>
              <label htmlFor="workspace">
                Workspace
              </label>

              <select
                id="workspace"
                value={selected}
                onChange={event =>
                  setSelected(event.target.value)
                }
              >
                {workspaces.map(workspace => (
                  <option
                    key={workspace.workspaceId}
                    value={workspace.workspaceId}
                  >
                    {workspace.name} — {workspace.role}
                  </option>
                ))}
              </select>
            </>
          ) : (
            <p>No accessible workspaces.</p>
          )}

          <div className="ops-empty">
            <Server aria-hidden="true" />

            <h2>Operations dashboard</h2>

            <p>
              Service monitoring and incident management
              will be available in upcoming features.
            </p>
          </div>
        </section>
      </main>
    )
  }

  const registering = mode === 'register'

  return (
    <main className="ops-shell ops-auth">
      <section className="ops-intro">
        {brand}

        <div>
          <p className="ops-eyebrow">
            IT OPERATIONS PLATFORM
          </p>

          <h1>
            Your infrastructure.
            <br />
            Under control.
          </h1>

          <p>
            A unified workspace for service monitoring,
            incident management and AI-assisted operations.
          </p>

          <div className="ops-feature">
            <Activity aria-hidden="true" />
            Service monitoring
          </div>

          <div className="ops-feature">
            <ShieldCheck aria-hidden="true" />
            Secure workspaces
          </div>

          <div className="ops-feature">
            <Server aria-hidden="true" />
            Incident management
          </div>
        </div>

        <p className="ops-foot">
          <LockKeyhole aria-hidden="true" />
          Secure workspace access
        </p>
      </section>

      <section
        className="ops-panel"
        aria-labelledby="auth-title"
      >
        <p className="ops-eyebrow">
          {registering ? 'GET STARTED' : 'SIGN IN'}
        </p>

        <h2 id="auth-title">
          {registering
            ? 'Create your account'
            : 'Welcome back'}
        </h2>

        <p>
          {registering
            ? 'Your personal workspace will be created automatically.'
            : 'Sign in to your workspace.'}
        </p>

        <form onSubmit={submit}>
          <label htmlFor="identifier">
            {registering
              ? 'Username'
              : 'Username or email'}
          </label>

          <input
            id="identifier"
            autoComplete="username"
            required
            value={identifier}
            onChange={event =>
              setIdentifier(event.target.value)
            }
            pattern={
              registering
                ? '[A-Za-z0-9_\\-]{3,50}'
                : undefined
            }
          />

          {registering && (
            <>
              <label htmlFor="email">
                Email
              </label>

              <input
                id="email"
                type="email"
                autoComplete="email"
                required
                maxLength={254}
                value={email}
                onChange={event =>
                  setEmail(event.target.value)
                }
              />
            </>
          )}

          <label htmlFor="password">
            Password
          </label>

          <div className="ops-password">
            <input
              id="password"
              type={visible ? 'text' : 'password'}
              autoComplete={
                registering
                  ? 'new-password'
                  : 'current-password'
              }
              required
              minLength={registering ? 12 : undefined}
              value={password}
              onChange={event =>
                setPassword(event.target.value)
              }
            />

            <button
              type="button"
              aria-label={
                visible
                  ? 'Hide password'
                  : 'Show password'
              }
              onClick={() =>
                setVisible(previous => !previous)
              }
            >
              {visible ? (
                <EyeOff aria-hidden="true" />
              ) : (
                <Eye aria-hidden="true" />
              )}
            </button>
          </div>

          {registering && (
            <>
              <small>
                At least 12 characters, up to 72 UTF-8 bytes.
              </small>

              <label htmlFor="confirmation">
                Confirm password
              </label>

              <input
                id="confirmation"
                type={visible ? 'text' : 'password'}
                autoComplete="new-password"
                required
                value={confirmation}
                onChange={event =>
                  setConfirmation(event.target.value)
                }
              />
            </>
          )}

          {error && (
            <p role="alert" className="ops-error">
              {error}
            </p>
          )}

          {notice && (
            <p role="status" className="ops-notice">
              {notice}
            </p>
          )}

          <button
            className="ops-primary"
            type="submit"
            disabled={busy}
          >
            {busy
              ? 'Please wait…'
              : registering
                ? 'Create account'
                : 'Sign in'}
          </button>
        </form>

        <div className="ops-switch">
          {registering
            ? 'Already have an account?'
            : 'New to OpsPilot?'}

          {' '}

          <button
            type="button"
            disabled={busy}
            onClick={() =>
              changeMode(registering ? 'login' : 'register')
            }
          >
            {registering
              ? 'Sign in instead'
              : 'Create an account'}
          </button>
        </div>
      </section>
    </main>
  )
}
