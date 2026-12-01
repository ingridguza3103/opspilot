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

See [AI configuration and benchmark tooling](scripts/ai/README.md) and [local observability](observability/README.md) for configuration and Grafana dashboards.

## Project Goals

- Automated application health monitoring
- Service availability and latency analytics
- Incident detection and management
- AI-assisted incident diagnostics
- Application observability
- CI/CD and automated quality assurance

## License

MIT (planned).
