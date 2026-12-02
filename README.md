# OpsPilot

A full-stack Hybrid AIOps and application monitoring platform combining deterministic operational intelligence with selective AI-powered diagnostics.

**[Live Demo](https://p01--opspilot--czph5fkhvykv.code.run/)** — Register an account and explore the platform using approved demonstration services.

## Features

- **Service Monitoring** — Automated health checks, availability tracking, response latency and adaptive recovery detection.
- **Incident Management** — Automatic incident detection, severity classification, alerts and incident lifecycle management.
- **Deployment Tracking** — GitHub webhook integration, CI/CD history and operational event correlation.
- **Hybrid AIOps** — Deterministic diagnostics with selective LLM-powered enrichment, evidence validation and investigation recommendations.
- **Operational Insights** — Current findings, historical reports and AI usage visibility.
- **Account Management** — Secure authentication, workspace isolation, account settings and session management.
- **Observability** — Prometheus metrics and Grafana dashboards.
- **Quality Assurance** — Automated testing, coverage enforcement, SonarQube analysis and CI/CD.

## Architecture

OpsPilot follows a **deterministic-first, AI-when-valuable** approach. Operational evidence is processed through predefined rules before eligible incidents receive optional AI enrichment.

The platform operates independently of AI availability, with persistent inference quotas, evidence deduplication and bounded background processing.

| Layer | Technology |
|---|---|
| Frontend | React, TypeScript, Vite |
| Backend | Java 21, Spring Boot |
| Database | PostgreSQL, Flyway |
| AI Inference | Cloudflare Workers AI — GPT-OSS 120B |
| Observability | Micrometer, Prometheus, Grafana |
| Infrastructure | Docker, Docker Compose, Northflank |
| CI/CD | GitHub Actions |
| Code Quality | SonarQube, JaCoCo, Vitest, ESLint |

## Local Development

### Prerequisites

- Java 21
- Node.js and npm
- Docker and Docker Compose

Use `.env.example` as the configuration reference and store credentials in an ignored `.env` file.

Start PostgreSQL:

`docker compose up -d --wait postgres`

Start the Spring Boot backend from `backend/` with the required database environment:

`./mvnw spring-boot:run`

Install dependencies and start the frontend from `frontend/`:

`npm ci && npm run dev`

The development interface is available at `http://localhost:5173`.

## Testing

Backend:

`./mvnw clean verify`

Frontend:

`npm run lint && npm run test:coverage && npm run build`

Regular automated tests do not require live AI credentials.

For local Prometheus and Grafana configuration, see [Observability](observability/README.md).

## Operational Constraints

OpsPilot is designed to operate within free-tier infrastructure.

- Monitoring uses scheduled observations rather than continuous availability measurement.
- Only approved public endpoints are actively monitored.
- AI enrichment is automatic, selective and advisory.
- Inference is limited to 10 daily attempts globally, 5 per workspace and a 5,000-Neuron internal daily budget.
- Core monitoring and deterministic diagnostics remain available when AI is disabled or unavailable.
- Account recovery by email and autonomous remediation are outside the project scope.

## Project Status

Completed and deployed as a personal portfolio project, demonstrating full-stack software engineering, DevOps, observability, application security and resource-efficient AI integration.