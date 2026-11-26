import { useEffect, useState } from 'react'
import { Activity, Server, ShieldCheck } from 'lucide-react'
import './App.css'

interface ApiStatus {
  application: string
  status: string
  version: string
  timestamp: string
}

function App() {
  const [data, setData] = useState<ApiStatus | null>(null)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    const controller = new AbortController()

    fetch('/api/v1/status', {
      signal: controller.signal,
    })
      .then((response) => {
        if (!response.ok) {
          throw new Error('Backend request failed')
        }

        return response.json()
      })
      .then((result: ApiStatus) => setData(result))
      .catch((err: Error) => {
        if (err.name !== 'AbortError') {
          setError(err.message)
        }
      })

    return () => controller.abort()
  }, [])

  return (
    <main className="container">
      <header>
        <Activity size={36} />
        <h1>OpsPilot</h1>
        <p>AI-powered IT Operations Platform</p>
      </header>

      <section className="status-card">
        <Server size={28} />

        <h2>Backend connectivity</h2>

        {error ? (
          <p className="offline">{error}</p>
        ) : data ? (
          <>
            <p className="online">
              {data.status === 'UP'
                ? 'Backend connected'
                : data.status}
            </p>

            <p>API version: {data.version}</p>

            <p>
              Last checked:{' '}
              {new Date(data.timestamp).toLocaleString()}
            </p>
          </>
        ) : (
          <p>Connecting to backend...</p>
        )}
      </section>

      <footer>
        <ShieldCheck size={18} />
        <span>OpsPilot · Development environment</span>
      </footer>
    </main>
  )
}

export default App
