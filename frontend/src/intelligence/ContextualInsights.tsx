import { useIntelligence } from './intelligenceApi'
import type { Insight } from './intelligenceApi'
import './intelligence.css'

function IncidentEnrichments({ workspace, reports }: Readonly<{ workspace: string; reports: Insight[] }>) {
  const { current, refresh } = useIntelligence('history', workspace)
  const matches = (current?.data?.insights ?? []).filter(item => item.enrichment?.status === 'SUCCEEDED' && item.enrichment.analysis && reports.some(report => report.serviceId === item.report.serviceId && report.facts.activeIncident && report.facts.activeIncident.id === item.report.facts.activeIncident?.id))
  // History is newest first. Show one successfully enriched snapshot per active incident.
  const unique = matches.filter((item, index) => matches.findIndex(previous => previous.report.serviceId === item.report.serviceId && previous.report.facts.activeIncident?.id === item.report.facts.activeIncident?.id) === index)
  return <section className="insight-ai"><h3>Historical AI analysis for active incidents</h3><p>Matched by incident and service ID, from the first history page. These hypotheses describe past evidence and are not confirmed causes.</p>{!current ? <p>Loading historical analysis…</p> : !current.data ? <p>Historical analysis unavailable.</p> : unique.length === 0 ? <p>No matching successful enrichment on this page.</p> : <ul>{unique.slice(0, 5).map(item => <li key={item.id}><b>{item.report.serviceName}</b><p>{item.enrichment?.analysis?.summary}</p><small>Observed {new Date(item.report.observedAt).toLocaleString()} · {item.enrichment?.model}</small></li>)}</ul>}<button type="button" className="ops-secondary" onClick={refresh}>Refresh historical analysis</button></section>
}

type Context = 'overview' | 'services' | 'incidents' | 'deployments'
export default function ContextualInsights({ workspace, context }: Readonly<{ workspace: string; context: Context }>) {
  const { current, refresh } = useIntelligence('summary', workspace)
  const findings = (current?.data?.services ?? []).flatMap(report => report.findings.filter(finding => {
    if (context === 'deployments') return finding.code.includes('DEPLOYMENT') || finding.code === 'CI_WITHOUT_RECORDED_DEPLOYMENT'
    if (context === 'incidents') return report.facts.activeIncident !== null
    return context === 'services' || finding.severity !== 'INFO'
  }).map(finding => ({ report, finding })))
  return <section className="dash-card insight-context"><header className="insight-heading"><h2>Operational findings</h2><a href="#/insights">Open Operational Insights</a></header><p>Current rule-based findings from the first service page. Historical AI analysis is available in Operational Insights.</p>
    {!current ? <p>Loading operational findings…</p> : !current.data ? <p>Operational findings unavailable.</p> : findings.length === 0 ? <p>No matching findings on the first service page.</p> : <ul>{findings.slice(0, 5).map(({ report, finding }) => <li key={`${report.serviceId}-${finding.code}`}><b>{report.serviceName} · {finding.severity}</b><p>{finding.summary}</p><p>{finding.recommendation}</p><small>Observed {new Date(report.observedAt).toLocaleString()}</small></li>)}</ul>}
    {findings.length > 5 && <p>Showing 5 of {findings.length} matching findings on this page.</p>}<button type="button" className="ops-secondary" onClick={refresh}>Refresh operational findings</button>{context === 'incidents' && current?.data && current.data.services.some(report => report.facts.activeIncident !== null) && <IncidentEnrichments workspace={workspace} reports={current.data.services} />}</section>
}
