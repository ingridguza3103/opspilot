# Hybrid operational intelligence — Features 7.2–7.3

OpsPilot's deterministic layer works independently of any inference provider. Feature 7.2 provides a
read-only current-state preview. Feature 7.3 adds automatic, persisted insight snapshots and optional
selective enrichment; neither is triggered by HTTP reads. The existing monitoring, incident and deployment
engines continue independently. Feature 7.4 will replace the Assistant placeholder with the Operational
Insights UI. No general-purpose chat, service analysis button, autonomous remediation or paid fallback.

## Data contract

`GET /api/v1/intelligence/summary?page=0` requires an authenticated session and `X-Workspace-Id` header.
Existing workspace read access is checked before any operational data is collected. Responses have
`observedAt`, `page`, `pageSize` (20), `hasMore` and `services`. Each service insight has:

- `serviceId`, `serviceName`, `environment`, `observedAt` (UI metadata, not model input);
- `facts` (verified counts, observed health state, latest check, active incident, relevant release/CI records);
- `evidence` (canonical E1–E9 IDs, generated text and source record IDs where available);
- `findings` (stable rule code, severity, explanation, runbook recommendation, evidence IDs);
- `enrichmentReason` (`NOT_ELIGIBLE`, `RECENT_DEPLOYMENT_CORRELATION`, `MIXED_FAILURE_SIGNALS`, or
  `PERSISTENT_AMBIGUOUS_FAILURE`). Eligibility is advisory, never authorization or an inference trigger.

The response is computed when read. Refreshing it consumes no AI quota. The preview requires no external inference. V11 adds persistence for the separate automatic worker.

## Evidence boundaries

- Exact current service registration must match an operator-approved monitoring target. Approved target
  samples are shared between registrations of that same endpoint by the existing monitoring design, not
  attributed to a different tenant's incident or deployment history. Disabled/unapproved services cannot
  select monitoring samples. No endpoint is contacted here.
- Completed adaptive, scheduled cycles only; manual and legacy samples are excluded. The window is at most
  24 hours, after service creation or its latest configuration-update audit event (including name-only updates,
  conservatively). Future timestamps are excluded. The newest 100 samples are kept; a truncated window is
  explicitly labelled and is ineligible for AI. Monitoring history currently has seven-day retention.
- Availability is a ratio of observed completed scheduled cycles, not a measured continuous SLA. Final success
  includes delayed recoveries; initial success requires `healthy` and `attempts=1`. Latency statistics use only
  healthy first-attempt checks. Missing samples yield null percentages, not zero. A latest check older than
  90 minutes is stale. Paused/disabled/unsupported states do not establish current health. This preview does
  not model in-progress checks; it describes the latest completed observation.
- Failure streak means consecutive **recorded** failed cycles, not a continuously verified outage. The first
  observed failure in that streak is not necessarily the actual onset. A recovered cycle is not proof of cold
  start. NOT_READY is a response-contract failure, not proof of a specific DB or dependency failure; the raw
  response body and application logs are not stored by the monitoring engine.
- Incidents and deployment/workflow records are scoped by workspace AND service. GitHub deployment records
  must match the service environment case-insensitively (no inferred aliases); manual deployment reports may
  lack environment. A successful CI workflow (`WORKFLOW`, `COMPLETED`, conclusion `SUCCESS`) is never proof of
  deployment. Recorded deployment events are reported state, not independent verification of runtime release.
- Correlation uses the latest matching `DEPLOYMENT` with recorded `SUCCESS` in the two hours at or before the
  first observed failure in the current recorded streak, after the current configuration cutoff. A later
  recorded deployment event is not evidence of a preceding release; the actual release may have started
  before its status timestamp. Timing does not establish cause. Missing records mean unconfirmed deployment.
- Latency increase rule requires at least three latest consecutive successful first-attempt cycles plus at
  least three earlier successful first-attempt observations. It matches when recent mean is at least twice
  baseline and at least 100 ms higher. This is a simple heuristic, not anomaly detection or causal analysis.

## Deterministic escalation eligibility

Healthy, recovered, stale, unsupported, paused, disabled, missing-data and truncated-window cases stay rule-only.
An eligible case must have a fresh failed scheduled check, at least two consecutive recorded failures, and an
active HIGH/CRITICAL incident opened within the current registration/configuration scope. It must also have one
of: a preceding successful deployment record within the correlation window; mixed failure classifications;
or at least three consecutive ambiguous failures (unknown classification, NOT_READY, or HTTP 5xx).
Known repeated timeout/transport/response-format failures remain rule-only unless other eligibility criteria match.

`OperationalInsight.compactEvidence()` constructs optional AI input from generated measurements, enums,
canonical evidence IDs, matched rules and fixed runbook text. It omits arbitrary names, endpoint URLs,
repository names, commit messages, deployment titles, user/actor data, raw payloads and source UUIDs. This is
allowlisted context construction, not a general-purpose secret redaction guarantee. Do not pass an entire
serialized insight, arbitrary user text or raw events to the AI gateway. A model's analysis must never
replace these verified facts or automatically execute actions.

## Feature 7.3: automatic persistence and enrichment

An independent single-thread scheduler polls every 60 seconds after an initial 60-second delay. Each tick
visits up to 20 registrations in UUID order (keyset pagination, wrapping at the end), saves all observed
state transitions, then attempts at most one eligible enrichment. The separate scheduler keeps provider
latency out of monitoring and incident scheduling. No unbounded queue, no inference retry. With more than
20 services, a complete pass takes multiple ticks; intermediate transitions between observations can be
missed. A routine successful probe or a changing observation timestamp alone does not create another
report. New failed/recovered cycles, meaningful rule/incident/release changes and configuration changes do.
Reports are snapshots as of `observedAt`, not live state. Use `/summary` for current observations.

V11 creates `operational_insights`, `ai_enrichments`, `ai_usage` and the singleton `ai_budget_lock`.
Service row locks serialize persistence for the same registration; the current report is committed
before inference. The enrichment fingerprint is separate from the state fingerprint: incident ID,
configuration, severity, failure classifications/HTTP status, release records and escalation reason.
Additional failed samples with the same material signature do not spend another request. A newer
snapshot does not copy an older enrichment onto different evidence; the older report remains in history.
The current report, active incident, service enablement and configuration are rechecked before reserving.
Historical reports older than 30 days are pruned in bounded batches except the latest report per service.
Deleting the service or workspace cascades its reports; the small accounting ledger intentionally retains
internal UUIDs/fingerprints and usage metadata, so deletion cannot refund quota or erase deduplication.
No raw prompts, credentials, response reasoning traces or webhook payloads are persisted by this workflow.

### Configuration (root `.env`, exported into the backend process)

```dotenv
OPSPILOT_INTELLIGENCE_ENABLED=true
OPSPILOT_AI_ENABLED=false
OPSPILOT_AI_PROVIDER=cloudflare
OPSPILOT_AI_CLOUDFLARE_MODEL=@cf/openai/gpt-oss-120b
OPSPILOT_AI_OPENROUTER_ENABLED=false
OPSPILOT_AI_APPROVED_WORKSPACES=
OPSPILOT_AI_GLOBAL_DAILY_LIMIT=10
OPSPILOT_AI_WORKSPACE_DAILY_LIMIT=5
OPSPILOT_AI_DAILY_NEURON_BUDGET=5000
OPSPILOT_AI_MAX_OUTPUT_TOKENS=1536
OPSPILOT_AI_TIMEOUT_SECONDS=45
```

Both automation and AI are disabled by default. With automation enabled and AI disabled, rule snapshots
are persisted even without provider credentials. Keep AI disabled for integration tests. After validation,
operators can opt in by setting `OPSPILOT_AI_ENABLED=true`, approving explicit workspace UUIDs (comma-separated)
and supplying the Cloudflare account ID and API token as runtime secrets. Newly registered workspaces are
not entitled to inference. Invalid allowlist entries fail closed. The automatic worker only accepts
Cloudflare GPT-OSS 120B; other provider adapters are retained for offline/development evaluation.
The optional local observability Compose stack does not yet forward these new variables automatically;
use the normal local Maven backend for 7.3. Never commit `.env` or expose credentials to React.

### Daily quota and failure handling

Defaults and maximums: 10 attempts globally, 5 per workspace, 5000 Neurons of internal daily accounting;
operators can lower them (0 disables reservations). A durable PostgreSQL row lock serializes reservations
and one in-flight attempt across instances/UTC dates. Each attempt reserves 500 Neurons; verified provider
usage reconciles successful responses, while failed/unknown usage retains the full charge. Input is limited
to 6000 UTF-8 bytes of generated evidence, output to 1536 tokens, and the existing gateway bounds timeouts
(5–90 seconds). A five-minute lease marks abandoned attempts failed without refund or retry. A late
completion cannot overwrite an expired reservation. An HTTP 429 blocks new attempts until the next UTC day;
other provider errors reject that material signature without repeating it automatically. UTC day is assigned
at reservation, and the ledger is retained across restarts. A provider might continue work after a timeout;
these controls are not an exactly-once guarantee or a substitute for provider quotas.

500 Neurons is a conservative estimate/reservation, not a provider-enforced per-request maximum. Actual
reported usage above the reservation is charged in full and can block future requests. Account usage outside
OpsPilot (including benchmarks), provider pricing changes and cross-midnight completion are not tracked
by this application ledger. Keep the Cloudflare account on Workers Free and review its authoritative usage
in the provider dashboard. No paid fallback or automatic provider switching. Invalid output leaves the
original deterministic finding available; schema/reference validation cannot guarantee semantic accuracy.

### Read-only APIs

All require authenticated workspace access via `X-Workspace-Id`; none starts a worker or inference call.

- `GET /api/v1/intelligence/summary?page=0`: existing current-state preview (20 services per page).
- `GET /api/v1/intelligence/history?page=0`: persisted snapshots (20 per page, newest first), including
  `id`, `observedAt`, `report` and nullable `enrichment` (status, provider/model, failure code, analysis,
  timestamps). `report` is immutable evidence for that analysis. `enrichment=null` means no recorded attempt,
  not necessarily that the insight was ineligible. Prior reports may remain rule-only.
- `GET /api/v1/intelligence/usage`: automation enabled, workspace approved, live AI enabled, workspace
  attempts/limit, UTC reset timestamp and availability (`DISABLED`, `AVAILABLE`, `WORKSPACE_LIMIT`,
  `GLOBAL_LIMIT`, `PROVIDER_RATE_LIMIT`). Availability is a quota/configuration view, not a promise of
  provider readiness or an inference trigger. No other workspace's identifiers or usage counts are returned.

### Local verification

Use a local development/test PostgreSQL database, never production. Export the local `.env`, then run:

```bash
python3 -m unittest discover -s scripts/ai -p 'test_*.py'
docker compose up -d --wait postgres
cd backend
OPSPILOT_AI_ENABLED=false OPSPILOT_INTELLIGENCE_ENABLED=false OPSPILOT_MONITORING_ENABLED=false ./mvnw \
  -Dtest=AiFoundationTest,RuleEngineTest,IntelligenceIntegrationTest,HybridSettingsTest,HybridIntelligenceIntegrationTest,HybridReservationConcurrencyTest test
OPSPILOT_AI_ENABLED=false OPSPILOT_INTELLIGENCE_ENABLED=false OPSPILOT_MONITORING_ENABLED=false ./mvnw clean verify
```

Synthetic fixtures and mock providers exercise actual SQL, policy, quota and result persistence without
remote inference. The concurrent reservation test uses two independent transactions and cleans up its own
committed fixtures; it requires a clean daily AI ledger (skips if the shared development ledger has attempts
or an in-flight reservation). The other integration tests use rollback. No live benchmark is required for 7.3.
For manual verification, start the backend with `OPSPILOT_INTELLIGENCE_ENABLED=true`,
`OPSPILOT_AI_ENABLED=false`, and normally enabled monitoring, log in, inspect `/history` after one polling tick
and `/usage` for disabled inference. Reloading these APIs should not change `ai_usage`.
