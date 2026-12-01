# Optional local observability stack

The production service remains a single Spring Boot/React container. This local stack is for an operator, not a public workspace dashboard. It starts another packaged OpsPilot instance using the same local PostgreSQL database, plus Prometheus and Grafana. The observed instance defaults to monitoring disabled so two local instances do not unnecessarily probe external endpoints.

From the repository root, after applying V7 and the metrics patch:

```bash
mkdir -p observability/.secrets
chmod 700 observability/.secrets
(umask 077; test -s observability/.secrets/metrics-token || openssl rand -hex 32 > observability/.secrets/metrics-token)
(umask 077; test -s observability/.secrets/grafana-password || openssl rand -hex 24 > observability/.secrets/grafana-password)
# The container's non-root Prometheus process needs read access to its bind-mounted token.
# The parent directory remains private, and the entire directory is git/Docker ignored.
chmod 644 observability/.secrets/metrics-token
export OPSPILOT_METRICS_TOKEN=$(cat observability/.secrets/metrics-token)
export GRAFANA_ADMIN_PASSWORD=$(cat observability/.secrets/grafana-password)
docker compose -f compose.yaml -f compose.observability.yaml config --quiet
docker compose -f compose.yaml -f compose.observability.yaml up -d --build
```

Open http://localhost:8081 (packaged app), http://localhost:9090/targets (Prometheus), http://localhost:3000 (Grafana; admin and the password in the local password file). The provisioned dashboard is under the OpsPilot folder. Prometheus and Grafana bind to localhost only.

Unauthenticated scrapes should fail:

```bash
curl -sS -o /dev/null -w '%{http_code}\n' http://localhost:8081/actuator/prometheus
curl -fsS -H "Authorization: Bearer $OPSPILOT_METRICS_TOKEN" http://localhost:8081/actuator/prometheus | head -30
```

To observe actual scheduled external checks in this packaged app, stop the development backend first, then export `OPSPILOT_OBS_MONITORING_ENABLED=true` and recreate only `opspilot-observed`. Avoid running independent development and production monitors continuously against the same Render services. Their databases and quota windows are independent.

Stop only these optional containers, leaving PostgreSQL and persisted data intact:

```bash
docker compose -f compose.yaml -f compose.observability.yaml stop opspilot-observed prometheus grafana
```

## Production

No additional Northflank services are required. Metrics export remains off unless the operator sets `OPSPILOT_METRICS_ENABLED=true`, `OPSPILOT_MANAGEMENT_ENDPOINTS=health,info,prometheus`, and a strong `OPSPILOT_METRICS_TOKEN`. Keep the token secret; use HTTPS for any remote scrape. The local Grafana dashboard does not imply a hosted production observability deployment. A future remote collector would require an explicit free-tier decision and access review.

Metrics are global operator data, not tenant-scoped application analytics. Do not expose Prometheus or Grafana publicly or give ordinary OpsPilot users the scrape credential. The monitoring metrics are rolling 24-hour database gauges, not monotonic counters; use max rather than sum across overlapping instances and inspect snapshot age. Data volume retention is seven days locally. Rotate the scrape token if disclosed and recreate the affected containers.

## GitHub deployment and workflow events

Set `OPSPILOT_GITHUB_WEBHOOK_KEY` to a persistent random 64-character hexadecimal value (`openssl rand -hex 32`) on the backend, including Northflank runtime variables when deploying. This is the encryption key for stored integration secrets, not the secret you paste into GitHub. Keep it private and retain it across restarts. A new key requires rotating all integration credentials. If absent or invalid, webhook integrations remain disabled; manual deployment records still work.

1. Register the target service in OpsPilot. In Settings → Repository integrations, enter the GitHub `owner/repository` and select the service. Create the webhook and copy the displayed secret once.
2. In the actual GitHub repository, open Settings → Webhooks → Add webhook. Set the displayed public HTTPS Payload URL, content type `application/json`, secret, and enable SSL verification. Select Workflow runs, Deployments and Deployment statuses. GitHub sends an initial ping. Do not use a localhost URL for real GitHub delivery.
3. Run a workflow and check the GitHub Recent Deliveries page and OpsPilot Deployments. A workflow result is not proof of a hosting release. Actual deployment status records appear only when GitHub emits deployment status events. Use the user-reported manual release form after verifying a Render/Northflank deployment if your host does not emit them.
4. Revoke a connection to disable its webhook. Creating the same repository connection rotates the secret immediately and keeps history. Update the GitHub secret afterward. No personal access token or outbound GitHub API calls are required.

The receiver accepts up to 256 KiB of JSON, 200 accepted deliveries per integration per 24 hours, and events whose timestamps are within the previous seven days (with five minutes of clock tolerance). Delivery ID and body digest are deduplicated for 30 days; deployment records retain 90 days. At most ten distinct repository integrations per workspace and 30 manually recorded deployments per workspace per day are accepted. Webhook raw bodies are not stored. Anyone with an integration secret can generate a valid signature; treat these as integration-reported events, not independently verified provider telemetry.

The public webhook endpoint also shares a process-wide 60-request/minute intake limit, independent of browser login and registration limits.

## Hybrid intelligence (7.5)

The local stack provisions **OpsPilot — Hybrid Intelligence** alongside the original operations dashboard.
The packaged observed instance enables deterministic insight persistence by default (`OPSPILOT_OBS_INTELLIGENCE_ENABLED=false`
opts out). It explicitly disables live AI and does not forward provider credentials. Stop the development backend before
running this stack to avoid overlapping local workers; enable `OPSPILOT_OBS_MONITORING_ENABLED=true` if fresh scheduled
monitoring is desired. Otherwise reports correctly describe the scheduler as paused.

The six panels use cached PostgreSQL gauges refreshed once per minute: UTC-day attempts/outcomes, charged versus
reported Neurons, known input/output tokens, mean recorded latency, retained reports in the last 24 hours (including
eligibility and whether an attempt is linked), and snapshot age. These are gauges, not monotonic counters; don't apply
`rate()` or sum them across replicas. A report without a linked attempt is not a measured inference saving: it may be
ineligible, unapproved, deduplicated, budget-blocked or simply not yet enriched. Zero usage with a stale snapshot is not
proof of no activity. No workspace IDs, service labels, prompts, model output or secrets are exported. The existing
operator bearer-token security applies. Keep production metrics disabled unless you explicitly provision a secure collector.
