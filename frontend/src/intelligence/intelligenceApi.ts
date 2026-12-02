import { sessionFetch } from '../shared/api/session'
import { useCallback, useEffect, useState } from 'react'
import { secureRequest, validWorkspace } from '../shared/api/csrf'

export interface Evidence { id: string; text: string; sourceIds: string[] }
export interface Finding { code: string; severity: string; summary: string; recommendation: string; evidenceIds: string[] }
export interface Facts {
  health: string; windowStart: string; sampleWindowTruncated: boolean; scheduledChecks: number; successfulChecks: number;
  finalAvailabilityPercent: number | null; initialSuccessPercent: number | null; averageFirstAttemptLatencyMs: number | null;
  recoveredChecks: number; consecutiveRecordedFailures: number; precedingDeploymentLagSeconds: number | null;
  latestSample: { checkedAt: string; httpStatus: number | null; failure: string; recoveryMs: number | null } | null;
  activeIncident: { id: string; status: string; severity: string; openedAt: string } | null
}
export interface Insight {
  serviceId: string; serviceName: string; environment: string; observedAt: string; facts: Facts;
  evidence: Evidence[]; findings: Finding[]; enrichmentReason: string
}
export interface Analysis {
  summary: string; hypotheses: { description: string; evidenceIds: string[] }[]; recommendations: string[]; limitations: string[]
}
export interface Enrichment {
  status: string; provider: string; model: string; failureCode: string | null; analysis: Analysis | null;
  startedAt: string; completedAt: string | null
}
export interface HistoryItem { id: number; observedAt: string; report: Insight; enrichment: Enrichment | null }
interface Page { page: number; pageSize: number; hasMore: boolean }
export interface Summary extends Page { observedAt: string; services: Insight[] }
export interface History extends Page { insights: HistoryItem[] }
export interface Usage {
  automationEnabled: boolean; workspaceApproved: boolean; liveAiEnabled: boolean; workspaceAttempts: number;
  workspaceDailyLimit: number; resetsAt: string; availability: string
}
interface Reports { summary: Summary; history: History; usage: Usage }
type Endpoint = keyof Reports

function object(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}
function text(value: unknown): value is string { return typeof value === 'string' }
function numeric(value: unknown): value is number { return typeof value === 'number' && Number.isFinite(value) }
function count(value: unknown): value is number { return numeric(value) && Number.isSafeInteger(value) && value >= 0 }
function nullableNumber(value: unknown) { return value === null || numeric(value) }
function date(value: unknown) { return text(value) && Number.isFinite(Date.parse(value)) }
function strings(value: unknown) { return Array.isArray(value) && value.every(text) }
function facts(value: unknown): boolean {
  if (!object(value)) return false
  const sample = value.latestSample
  const incident = value.activeIncident
  return text(value.health) && date(value.windowStart) && typeof value.sampleWindowTruncated === 'boolean' &&
    [value.scheduledChecks, value.successfulChecks, value.recoveredChecks, value.consecutiveRecordedFailures].every(count) &&
    [value.finalAvailabilityPercent, value.initialSuccessPercent, value.averageFirstAttemptLatencyMs, value.precedingDeploymentLagSeconds].every(nullableNumber) &&
    (sample === null || (object(sample) && date(sample.checkedAt) && nullableNumber(sample.httpStatus) && text(sample.failure) && nullableNumber(sample.recoveryMs))) &&
    (incident === null || (object(incident) && text(incident.id) && text(incident.status) && text(incident.severity) && date(incident.openedAt)))
}
function insight(value: unknown): boolean {
  return object(value) && text(value.serviceId) && validWorkspace(value.serviceId) && text(value.serviceName) && text(value.environment) &&
    date(value.observedAt) && facts(value.facts) && text(value.enrichmentReason) &&
    Array.isArray(value.evidence) && value.evidence.every(item => object(item) && text(item.id) && text(item.text) && strings(item.sourceIds)) &&
    Array.isArray(value.findings) && value.findings.every(item => object(item) && text(item.code) && text(item.severity) && text(item.summary) && text(item.recommendation) && strings(item.evidenceIds))
}
function analysis(value: unknown): boolean {
  return object(value) && text(value.summary) && strings(value.recommendations) && strings(value.limitations) &&
    Array.isArray(value.hypotheses) && value.hypotheses.every(item => object(item) && text(item.description) && strings(item.evidenceIds))
}
function enrichment(value: unknown): boolean {
  return value === null || (object(value) && text(value.status) && text(value.provider) && text(value.model) &&
    (value.failureCode === null || text(value.failureCode)) && date(value.startedAt) &&
    (value.completedAt === null || date(value.completedAt)) && (value.analysis === null || analysis(value.analysis)))
}
function validResponse(endpoint: Endpoint, value: unknown, page: number): boolean {
  if (!object(value)) return false
  if (endpoint === 'usage') return typeof value.automationEnabled === 'boolean' && typeof value.workspaceApproved === 'boolean' &&
    typeof value.liveAiEnabled === 'boolean' && count(value.workspaceAttempts) && count(value.workspaceDailyLimit) && date(value.resetsAt) && text(value.availability)
  if (value.page !== page || !count(value.pageSize) || typeof value.hasMore !== 'boolean') return false
  if (endpoint === 'summary') return date(value.observedAt) && Array.isArray(value.services) && value.services.every(insight)
  return Array.isArray(value.insights) && value.insights.every(item => object(item) && count(item.id) && date(item.observedAt) && insight(item.report) && enrichment(item.enrichment))
}

export async function readIntelligence<K extends Endpoint>(endpoint: K, workspace: string, page: number, signal: AbortSignal): Promise<Reports[K]> {
  if (!validWorkspace(workspace) || !count(page) || page > 10000) throw new Error('Invalid intelligence request.')
  const options = { ...secureRequest, method: 'GET', signal, headers: { 'X-Workspace-Id': workspace } }
  const query = new URLSearchParams({ page: String(page) })
  let response: Response
  if (endpoint === 'summary') response = await sessionFetch(`/api/v1/intelligence/summary?${query}`, options)
  else if (endpoint === 'history') response = await sessionFetch(`/api/v1/intelligence/history?${query}`, options)
  else response = await sessionFetch('/api/v1/intelligence/usage', options)
  if (!response.ok) throw new Error('Unable to load intelligence data.')
  const data: unknown = await response.json()
  if (!validResponse(endpoint, data, page)) throw new Error('Invalid intelligence response.')
  return data as Reports[K]
}

export function useIntelligence<K extends Endpoint>(endpoint: K, workspace: string, page = 0) {
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<{ workspace: string; endpoint: K; page: number; revision: number; data: Reports[K] | null } | null>(null)
  useEffect(() => {
    if (!validWorkspace(workspace)) return
    const controller = new AbortController()
    void readIntelligence(endpoint, workspace, page, controller.signal).then(data => {
      if (!controller.signal.aborted) setResult({ workspace, endpoint, page, revision, data })
    }).catch(() => {
      if (!controller.signal.aborted) setResult({ workspace, endpoint, page, revision, data: null })
    })
    return () => controller.abort()
  }, [endpoint, workspace, page, revision])
  const current = result?.workspace === workspace && result.endpoint === endpoint && result.page === page && result.revision === revision ? result : null
  const refresh = useCallback(() => setRevision(value => value + 1), [])
  return { current, refresh }
}
