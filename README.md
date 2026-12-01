# OpsPilot

Hybrid AIOps and Application Monitoring Platform.

## Overview

OpsPilot is an open-source portfolio project designed to
demonstrate application monitoring, incident management,
observability, automation and AI-assisted diagnostics.

## Technology Stack

- Java 21
- Spring Boot
- React
- TypeScript
- PostgreSQL
- Docker Compose
- Maven

## Development Status

Feature 7 — hybrid operational intelligence: deterministic monitoring and deployment findings, persisted reports, selective budget-limited AI enrichment, a read-only Operational Insights UI, and optional operator observability. Automatic processing and live AI are opt-in for the normal deployment. The release checklist includes an isolated, explicit live-provider smoke test and production validation.

When live AI is enabled, all workspaces are eligible by default, subject to deterministic escalation, deduplication and persistent quotas. Operators can restrict eligibility to a comma-separated UUID list with `OPSPILOT_AI_APPROVED_WORKSPACES`, or set it to an empty value to exclude all workspaces. The default global limit is 10 attempts per UTC day, with 5 per workspace and a 5,000-Neuron application budget.

## Configuration and validation

Use `.env.example` as the local configuration reference. Keep actual credentials in an ignored `.env` file or in deployment runtime secrets.

- Set `OPSPILOT_INTELLIGENCE_ENABLED=true` to persist operational insights automatically.
- Set `OPSPILOT_AI_ENABLED=true` only when Cloudflare credentials are configured and live enrichment is desired.
- Cloudflare Workers AI (`@cf/openai/gpt-oss-120b`) is the supported inference backend. Keep the Cloudflare account on its free plan; application-side quotas do not enforce the provider billing plan or account-wide usage outside OpsPilot.
- `OPSPILOT_AI_PROVIDER=cloudflare` and `OPSPILOT_AI_CLOUDFLARE_MODEL=@cf/openai/gpt-oss-120b` are the supported values. Other provider or model settings fail closed.
- Set `CLOUDFLARE_ACCOUNT_ID` and `CLOUDFLARE_API_TOKEN` through the backend environment, never the frontend.
- Deterministic analysis remains available independently of AI availability. Reading reports does not initiate inference.

The standalone provider benchmark was retired after model selection. Validate the actual application with the Java and frontend regression suites (`./mvnw clean verify` from `backend/`; `npm ci`, `npm run lint`, `npm run test:coverage`, and `npm run build` from `frontend/`). Start the local development database with `docker compose up -d --wait postgres` and supply the backend database environment before running Maven. Use `npm run dev` in `frontend/` for the development UI.

`HybridLiveSmokeTest` remains an explicit, opt-in live-provider integration test. It requires `OPSPILOT_LIVE_AI_SMOKE=true`, exported Cloudflare credentials, and a fresh dedicated PostgreSQL database named `opspilot_ai_smoke` on local port 5434. Never run it against production or repeatedly recreate the database to bypass its one-attempt guard. Regular CI does not require live AI credentials.

See [local observability](observability/README.md) for Prometheus and Grafana setup.

## Project Goals

- Automated application health monitoring
- Service availability and latency analytics
- Incident detection and management
- AI-assisted incident diagnostics
- Application observability
- CI/CD and automated quality assurance

## License

MIT (planned).
