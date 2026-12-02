import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import OperationalInsights from './OperationalInsights'
import ContextualInsights from './ContextualInsights'
import { readIntelligence } from './intelligenceApi'
import type { Insight, Usage } from './intelligenceApi'

const workspace = '10000000-0000-4000-8000-000000000001'
const other = '10000000-0000-4000-8000-000000000002'
const time = '2026-12-01T10:00:00Z'
const report: Insight = {
  serviceId: workspace, serviceName: 'Budget Assistant', environment: 'PRODUCTION', observedAt: time,
  facts: { health: 'FAILED', windowStart: time, sampleWindowTruncated: false, scheduledChecks: 3, successfulChecks: 0, finalAvailabilityPercent: 0, initialSuccessPercent: null, averageFirstAttemptLatencyMs: 42, recoveredChecks: 0, consecutiveRecordedFailures: 3, precedingDeploymentLagSeconds: 100, latestSample: { checkedAt: time, httpStatus: 503, failure: 'HTTP_STATUS', recoveryMs: null }, activeIncident: { id: workspace, status: 'OPEN', severity: 'HIGH', openedAt: time } },
  findings: [{ code: 'DEPLOYMENT_TEMPORAL_CORRELATION', severity: 'HIGH', summary: 'Observed failure after release.', recommendation: 'Inspect logs.', evidenceIds: ['E1'] }],
  evidence: [{ id: 'E1', text: 'Three failures recorded.', sourceIds: ['1'] }], enrichmentReason: 'RECENT_DEPLOYMENT_CORRELATION',
}
const usage: Usage = { automationEnabled: true, workspaceApproved: false, liveAiEnabled: false, workspaceAttempts: 0, workspaceDailyLimit: 5, resetsAt: time, availability: 'DISABLED' }
const enrichment = { status: 'SUCCEEDED', provider: 'cloudflare', model: 'gpt-oss-120b', failureCode: null, startedAt: time, completedAt: time, analysis: { summary: 'Investigate configuration.', hypotheses: [{ description: 'Possible regression', evidenceIds: ['E1'] }], recommendations: ['Review release'], limitations: ['No logs'] } }
const request = vi.fn()
function respond(data: unknown) { return { ok: true, json: async () => data } }
function fixtures(url: string) {
  if (url.includes('/usage')) return respond(usage)
  const page = url.includes('page=1') ? 1 : 0
  if (url.includes('/history')) return respond({ page, pageSize: 20, hasMore: page === 0, insights: page === 0 ? [{ id: 1, observedAt: time, report, enrichment }, { id: 2, observedAt: time, report: { ...report, serviceName: 'Calorie Tracker' }, enrichment: null }] : [] })
  return respond({ page, pageSize: 20, hasMore: page === 0, observedAt: time, services: page === 0 ? [report] : [] })
}
beforeEach(() => { request.mockReset(); request.mockImplementation(async (url: string) => fixtures(url)); vi.stubGlobal('fetch', request) })
afterEach(() => { cleanup(); vi.unstubAllGlobals() })

describe('Operational Insights', () => {
  it('renders current facts, quotas and evidence without inference', async () => {
    render(<OperationalInsights workspace={workspace} />)
    expect(await screen.findByText('Budget Assistant')).toBeInTheDocument()
    expect(await screen.findByText('Live AI disabled')).toBeInTheDocument()
    fireEvent.click(screen.getByText('Configuration and quota details'))
    expect(screen.getByText('Workspace AI access')).toBeInTheDocument()
    expect(screen.getByText('Not allowed')).toBeInTheDocument()
    expect(screen.getByText('Workspace daily attempts: 0 / 5')).toBeInTheDocument()
    fireEvent.click(screen.getByText('Verified facts and evidence'))
    expect(screen.getByText('Observed availability')).toBeInTheDocument()
    expect(screen.getByText('0.0%')).toBeInTheDocument()
    expect(screen.getByText('Unknown')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Next' }))
    expect(await screen.findByText('No registered services on this page.')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Previous' }))
    expect(await screen.findByText('Budget Assistant')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Refresh findings' }))
    expect(await screen.findByText('Budget Assistant')).toBeInTheDocument()
    for (const [url, options] of request.mock.calls) {
      expect(url).toMatch(/^\/api\/v1\/intelligence\//)
      expect(options).toMatchObject({ method: 'GET', headers: { 'X-Workspace-Id': workspace }, redirect: 'error' })
    }
  })
  it('filters historical enrichment and paginates without treating hypotheses as facts', async () => {
    render(<OperationalInsights workspace={workspace} />)
    fireEvent.click(screen.getByRole('button', { name: 'Insight history' }))
    expect(await screen.findByText('Investigate configuration.')).toBeInTheDocument()
    expect(screen.getByText('AI interpretation of this historical snapshot, not verified root cause.')).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText('Filter this page'), { target: { value: 'ai' } })
    expect(screen.queryByText('Calorie Tracker')).not.toBeInTheDocument()
    fireEvent.change(screen.getByLabelText('Filter this page'), { target: { value: 'rule' } })
    expect(screen.queryByText('Budget Assistant')).not.toBeInTheDocument()
    expect(screen.getByText('Calorie Tracker')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Next' }))
    expect(await screen.findByText('No matching reports on this page.')).toBeInTheDocument()
  })
  it('handles provider failures and refreshes independently', async () => {
    request.mockImplementation(async (url: string) => url.includes('/usage') ? { ok: false } : fixtures(url))
    render(<OperationalInsights workspace={workspace} />)
    expect(await screen.findByText('AI availability unavailable.')).toBeInTheDocument()
    expect(await screen.findByText('Budget Assistant')).toBeInTheDocument()
    request.mockImplementation(async (url: string) => url.includes('/usage') ? respond({ ...usage, availability: 'PROVIDER_RATE_LIMIT', liveAiEnabled: true, workspaceApproved: true }) : fixtures(url))
    fireEvent.click(screen.getByRole('button', { name: 'Refresh AI availability' }))
    expect(await screen.findByText('Provider rate-limited')).toBeInTheDocument()
    fireEvent.click(screen.getByText('Configuration and quota details'))
    expect(screen.getByText('Allowed')).toBeInTheDocument()
  })
  it('does not display reports from a previous workspace', async () => {
    const view = render(<OperationalInsights workspace={workspace} />)
    expect(await screen.findByText('Budget Assistant')).toBeInTheDocument()
    request.mockImplementation(async (url: string) => url.includes('/usage') ? respond(usage) : respond({ page: 0, pageSize: 20, hasMore: false, observedAt: time, services: [] }))
    view.rerender(<OperationalInsights workspace={other} />)
    expect(screen.queryByText('Budget Assistant')).not.toBeInTheDocument()
    expect(await screen.findByText('No registered services on this page.')).toBeInTheDocument()
  })
  it('preserves deterministic reports when historical AI fails', async () => {
    request.mockImplementation(async (url: string) => url.includes('/history') ? respond({ page: 0, pageSize: 20, hasMore: false, insights: [{ id: 1, observedAt: time, report, enrichment: { ...enrichment, status: 'FAILED', analysis: null, failureCode: 'RATE_LIMIT' } }] }) : fixtures(url))
    render(<OperationalInsights workspace={workspace} />)
    fireEvent.click(screen.getByRole('button', { name: 'Insight history' }))
    expect(await screen.findByText('Deterministic findings remain available. Reason: rate limit.')).toBeInTheDocument()
    expect(screen.getByText('Observed failure after release.')).toBeInTheDocument()
  })
})

describe('context and API boundaries', () => {
  it.each(['overview', 'services', 'incidents', 'deployments'] as const)('shows relevant findings on %s', async context => {
    render(<ContextualInsights workspace={workspace} context={context} />)
    expect(await screen.findByText('Observed failure after release.')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Open Operational Insights' })).toHaveAttribute('href', '#/insights')
  })
  it('shows historical AI only for a matching active incident', async () => {
    render(<ContextualInsights workspace={workspace} context="incidents" />)
    expect(await screen.findByText('Investigate configuration.')).toBeInTheDocument()
    expect(screen.getByText('Historical AI analysis for active incidents')).toBeInTheDocument()
  })
  it('rejects invalid workspace, pages, failed and malformed responses', async () => {
    const signal = new AbortController().signal
    await expect(readIntelligence('summary', 'invalid', 0, signal)).rejects.toThrow('Invalid intelligence request.')
    await expect(readIntelligence('summary', workspace, -1, signal)).rejects.toThrow('Invalid intelligence request.')
    expect(request).not.toHaveBeenCalled()
    request.mockResolvedValueOnce({ ok: false })
    await expect(readIntelligence('summary', workspace, 0, signal)).rejects.toThrow('Unable to load')
    request.mockResolvedValueOnce(respond({ page: 0, pageSize: 20, hasMore: false, observedAt: time, services: [{ ...report, evidence: null }] }))
    await expect(readIntelligence('summary', workspace, 0, signal)).rejects.toThrow('Invalid intelligence response.')
    request.mockResolvedValueOnce(respond({ ...usage, workspaceAttempts: -1 }))
    await expect(readIntelligence('usage', workspace, 0, signal)).rejects.toThrow('Invalid intelligence response.')
    request.mockResolvedValueOnce(respond({ page: 0, pageSize: 20, hasMore: false, insights: [{ id: 1, observedAt: time, report, enrichment: { ...enrichment, analysis: {} } }] }))
    await expect(readIntelligence('history', workspace, 0, signal)).rejects.toThrow('Invalid intelligence response.')
  })
  it('allows retry of current and contextual failures', async () => {
    request.mockResolvedValue({ ok: false })
    render(<ContextualInsights workspace={workspace} context="overview" />)
    expect(await screen.findByText('Operational findings unavailable.')).toBeInTheDocument()
    request.mockImplementation(async (url: string) => fixtures(url))
    fireEvent.click(screen.getByRole('button', { name: 'Refresh operational findings' }))
    await waitFor(() => expect(screen.getByText('Observed failure after release.')).toBeInTheDocument())
  })
})
