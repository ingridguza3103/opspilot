import { useState } from 'react'
import { useIntelligence } from './intelligenceApi'
import type { Insight, Enrichment, Usage } from './intelligenceApi'
import './intelligence.css'

function label(value: string) { return value.toLowerCase().replaceAll('_', ' ') }
function timestamp(value: string) { return new Date(value).toLocaleString() }
function percent(value: number | null) { return value === null ? 'Unknown' : `${value.toFixed(1)}%` }

function Report({ report, enrichment }: Readonly<{ report: Insight; enrichment?: Enrichment | null }>) {
  const { facts } = report
  const analysis = enrichment?.status === 'SUCCEEDED' ? enrichment.analysis : null
  return <article className="insight-report">
    <header className="insight-heading"><div><h3>{report.serviceName}</h3><p>{report.environment} · Observed {timestamp(report.observedAt)}</p></div><span className={`insight-tag insight-health-${facts.health.toLowerCase()}`}>{label(facts.health)}</span></header>
    <p>{analysis ? 'AI-enriched' : 'Rule-based'} · {report.enrichmentReason === 'NOT_ELIGIBLE' ? 'No AI needed under current policy' : `AI eligible: ${label(report.enrichmentReason)}`}</p>
    {report.findings.map(finding => <section key={finding.code} className="insight-finding"><h4>{label(finding.code)} <span className={`insight-severity insight-${finding.severity.toLowerCase()}`}>{finding.severity}</span></h4><p>{finding.summary}</p><p><b>Runbook:</b> {finding.recommendation}</p><small>Evidence: {finding.evidenceIds.join(', ')}</small></section>)}
    <details><summary>Verified facts and evidence</summary>
      <p>Scheduled observations since {timestamp(facts.windowStart)}. {facts.sampleWindowTruncated && 'Sample window truncated. ' }Manual checks are excluded.</p>
      <dl className="insight-facts"><div><dt>Observed availability</dt><dd>{percent(facts.finalAvailabilityPercent)}</dd></div><div><dt>Initial success</dt><dd>{percent(facts.initialSuccessPercent)}</dd></div><div><dt>Successful / scheduled checks</dt><dd>{facts.successfulChecks} / {facts.scheduledChecks}</dd></div><div><dt>Recovered checks</dt><dd>{facts.recoveredChecks}</dd></div><div><dt>Consecutive recorded failures</dt><dd>{facts.consecutiveRecordedFailures}</dd></div><div><dt>Average first-attempt latency</dt><dd>{facts.averageFirstAttemptLatencyMs === null ? 'Unknown' : `${facts.averageFirstAttemptLatencyMs.toFixed(1)} ms`}</dd></div></dl>
      {facts.latestSample && <p>Latest sample: {timestamp(facts.latestSample.checkedAt)} · HTTP {facts.latestSample.httpStatus ?? 'unknown'} · {label(facts.latestSample.failure)}</p>}
      {facts.activeIncident && <p>Recorded incident: {label(facts.activeIncident.status)} · {facts.activeIncident.severity} · Opened {timestamp(facts.activeIncident.openedAt)}</p>}
      {facts.precedingDeploymentLagSeconds !== null && <p>Recorded preceding deployment interval: {facts.precedingDeploymentLagSeconds} seconds. Timing does not establish causation.</p>}
      <ul>{report.evidence.map(item => <li key={item.id}><b>{item.id}:</b> {item.text} <small>Sources: {item.sourceIds.join(', ') || 'none'}</small></li>)}</ul>
    </details>
    {enrichment && <section className="insight-ai"><h4>AI enrichment · {label(enrichment.status)}</h4><p>{enrichment.provider} · {enrichment.model} · Started {timestamp(enrichment.startedAt)}</p>
      {analysis ? <><p>AI interpretation of this historical snapshot, not verified root cause.</p><p>{analysis.summary}</p><h4>Hypotheses</h4>{analysis.hypotheses.length ? <ul>{analysis.hypotheses.map((item, index) => <li key={`${index}-${item.description}`}>{item.description} (Evidence: {item.evidenceIds.join(', ')})</li>)}</ul> : <p>No hypotheses supplied.</p>}<h4>Investigation recommendations</h4><ul>{analysis.recommendations.map((item, index) => <li key={`${index}-${item}`}>{item}</li>)}</ul><h4>Limitations</h4><ul>{analysis.limitations.map((item, index) => <li key={`${index}-${item}`}>{item}</li>)}</ul></> : <p>Deterministic findings remain available.{enrichment.failureCode && ` Reason: ${label(enrichment.failureCode)}.`}</p>}
    </section>}
  </article>
}

const availabilityMessages: Record<string, string> = {
  AVAILABLE: 'Automatic AI enrichment available', DISABLED: 'Live AI disabled', PROVIDER_RATE_LIMIT: 'Provider rate-limited', WORKSPACE_LIMIT: 'Workspace daily limit reached', GLOBAL_LIMIT: 'Global AI budget or request limit reached',
}
function UsagePanel({ usage }: Readonly<{ usage: Usage }>) {
  return <section className="dash-card insight-usage"><div className="insight-usage-top"><div><h2>Intelligence availability</h2><p>{availabilityMessages[usage.availability] ?? label(usage.availability)}</p><small>{usage.automationEnabled ? 'Automatic history enabled' : 'Automatic history disabled'}</small></div><div className="insight-quota"><label htmlFor="insight-quota">Workspace daily attempts: {usage.workspaceAttempts} / {usage.workspaceDailyLimit}</label><progress id="insight-quota" max={Math.max(1, usage.workspaceDailyLimit)} value={Math.min(usage.workspaceAttempts, usage.workspaceDailyLimit)} /></div></div><details><summary>Configuration and quota details</summary><p>Deterministic analysis does not consume AI allowance.</p><dl className="insight-facts"><div><dt>Automatic persistence</dt><dd>{usage.automationEnabled ? 'Enabled' : 'Disabled'}</dd></div><div><dt>Workspace AI access</dt><dd>{usage.workspaceApproved ? 'Allowed' : 'Not allowed'}</dd></div><div><dt>Live AI</dt><dd>{usage.liveAiEnabled ? 'Enabled' : 'Disabled'}</dd></div></dl><p>Resets {timestamp(usage.resetsAt)} (local time). Global limits may apply earlier.</p></details></section>
}

function Pagination({ page, hasMore, setPage }: Readonly<{ page: number; hasMore: boolean; setPage: (page: number) => void }>) {
  return <nav aria-label="Insight pagination" className="insight-controls"><button type="button" className="ops-secondary" disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</button><span>Page {page + 1}</span><button type="button" className="ops-secondary" disabled={!hasMore || page >= 10000} onClick={() => setPage(page + 1)}>Next</button></nav>
}

function Current({ workspace }: Readonly<{ workspace: string }>) {
  const [page, setPage] = useState(0)
  const { current, refresh } = useIntelligence('summary', workspace, page)
  return <section className="dash-card"><header className="insight-heading"><h2>Current findings</h2><button type="button" className="ops-secondary" onClick={refresh}>Refresh findings</button></header>
    {!current ? <p>Loading current findings…</p> : !current.data ? <p>Current findings unavailable. Refresh to retry.</p> : <><p>Observed {timestamp(current.data.observedAt)} · {current.data.services.length} services on this page.</p>{current.data.services.length > 0 && <div className="insight-page-stats" aria-label="Current page service counts"><div><span>Healthy</span><b>{current.data.services.filter(item => item.facts.health === 'HEALTHY').length}</b></div><div><span>Recovered</span><b>{current.data.services.filter(item => item.facts.health === 'RECOVERED').length}</b></div><div><span>Failed</span><b>{current.data.services.filter(item => item.facts.health === 'FAILED').length}</b></div><div><span>Other / unknown</span><b>{current.data.services.filter(item => !['HEALTHY', 'RECOVERED', 'FAILED'].includes(item.facts.health)).length}</b></div></div>}{current.data.services.length === 0 && <p>No registered services on this page.</p>}{current.data.services.map(report => <Report key={report.serviceId} report={report} />)}</>}
    <Pagination page={page} hasMore={current?.data?.hasMore ?? false} setPage={setPage} />
  </section>
}

function History({ workspace }: Readonly<{ workspace: string }>) {
  const [page, setPage] = useState(0)
  const [filter, setFilter] = useState('all')
  const { current, refresh } = useIntelligence('history', workspace, page)
  const items = current?.data?.insights ?? []
  const visible = items.filter(item => filter === 'all' || (filter === 'ai' ? item.enrichment?.status === 'SUCCEEDED' && !!item.enrichment.analysis : item.enrichment?.status !== 'SUCCEEDED' || !item.enrichment.analysis))
  return <section className="dash-card"><header className="insight-heading"><h2>Insight history</h2><button type="button" className="ops-secondary" onClick={refresh}>Refresh history</button></header><div className="insight-controls"><label htmlFor="insight-filter">Filter this page</label><select id="insight-filter" value={filter} onChange={event => setFilter(event.target.value)}><option value="all">All reports</option><option value="rule">Rule-based</option><option value="ai">AI-enriched</option></select></div>
    {!current ? <p>Loading insight history…</p> : !current.data ? <p>Insight history unavailable. Refresh to retry.</p> : <><p>{visible.length} of {items.length} reports on this page · {items.filter(item => item.enrichment?.status === 'SUCCEEDED' && item.enrichment.analysis).length} AI-enriched. Historical observations may differ from current health.</p>{visible.length === 0 && <p>No matching reports on this page.</p>}{visible.map(item => <Report key={item.id} report={item.report} enrichment={item.enrichment} />)}</>}
    <Pagination page={page} hasMore={current?.data?.hasMore ?? false} setPage={setPage} />
  </section>
}

export default function OperationalInsights({ workspace }: Readonly<{ workspace: string }>) {
  const [view, setView] = useState<'current' | 'history'>('current')
  const { current, refresh } = useIntelligence('usage', workspace)
  return <div className="intelligence-page"><p className="insight-intro">Reading reports never triggers inference.</p>{current?.data ? <UsagePanel usage={current.data} /> : <section className="dash-card"><p>{current ? 'AI availability unavailable.' : 'Loading AI availability…'}</p></section>}<div className="insight-controls"><button type="button" className="ops-secondary" aria-pressed={view === 'current'} onClick={() => setView('current')}>Current findings</button><button type="button" className="ops-secondary" aria-pressed={view === 'history'} onClick={() => setView('history')}>Insight history</button><button type="button" className="ops-secondary" onClick={refresh}>Refresh AI availability</button></div>{view === 'current' ? <Current workspace={workspace} /> : <History workspace={workspace} />}</div>
}
