package com.opspilot.deployments;

import com.opspilot.operations.OperationalEvents;
import com.opspilot.operations.OperationalEvents.Type;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
class GitHubWebhookService {
    private static final Set<String> SUPPORTED_WEBHOOK_EVENTS = Set.of("ping", "workflow_run", "deployment", "deployment_status");
    private final JdbcTemplate jdbc;
    private final GitHubSecrets secrets;
    private final OperationalEvents events;
    private final ObjectMapper json = new ObjectMapper();

    GitHubWebhookService(JdbcTemplate jdbc, GitHubSecrets secrets, OperationalEvents events) { this.jdbc = jdbc; this.secrets = secrets; this.events = events; }

    record Integration(UUID workspace, UUID service, String serviceName, String repository, byte[] encrypted) {
        Integration {
            encrypted = encrypted.clone();
        }

        @Override
        public byte[] encrypted() {
            return encrypted.clone();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Integration that
                    && Objects.equals(workspace, that.workspace)
                    && Objects.equals(service, that.service)
                    && Objects.equals(serviceName, that.serviceName)
                    && Objects.equals(repository, that.repository)
                    && Arrays.equals(encrypted, that.encrypted);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(workspace, service, serviceName, repository) + Arrays.hashCode(encrypted);
        }

        @Override
        public String toString() {
            return "Integration[workspace=" + workspace + ", service=" + service
                    + ", serviceName=" + serviceName + ", repository=" + repository + ", encrypted=[REDACTED]]";
        }
    }
    private record Record(String kind, String externalId, String title, String branch, String sha, String environment,
                          String status, String conclusion, Instant time) {}

    @Transactional
    public void receive(UUID id, String event, UUID delivery, String signature, byte[] body) {
        secrets.requireEnabled();
        if (!SUPPORTED_WEBHOOK_EVENTS.contains(event)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported webhook event");
        var integrations = jdbc.query("""
                SELECT g.workspace_id, g.service_id, COALESCE(s.name, 'Deleted service') AS service_name, g.repository, g.secret_ciphertext
                FROM github_integrations g LEFT JOIN monitored_services s ON s.id = g.service_id
                WHERE g.id = ? AND g.active FOR UPDATE OF g
                """, (row, n) -> new Integration(row.getObject("workspace_id", UUID.class), row.getObject("service_id", UUID.class),
                row.getString("service_name"), row.getString("repository"), row.getBytes("secret_ciphertext")), id);
        if (integrations.isEmpty() || !secrets.verify(id, integrations.getFirst().encrypted(), signature, body)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        Integration integration = integrations.getFirst();
        JsonNode payload = parse(body);
        if (!integration.repository().equalsIgnoreCase(payload.path("repository").path("full_name").asText()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Repository does not match integration");
        // Both delivery ID and raw body digest are deduplicated. No raw payload is retained.
        int inserted = jdbc.update("INSERT INTO github_deliveries(integration_id, delivery_id, payload_digest) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
                id, delivery, digest(body));
        if (inserted == 0) return;
        if (jdbc.queryForObject("SELECT COUNT(*) FROM github_deliveries WHERE integration_id = ? AND received_at >= CURRENT_TIMESTAMP - INTERVAL '24 hours'", Long.class, id) > 200)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        if (!event.equals("ping")) {
            Record record = decode(event, payload);
            if (record.time().isBefore(Instant.now().minus(7, ChronoUnit.DAYS)) || record.time().isAfter(Instant.now().plusSeconds(300)))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Webhook event timestamp outside accepted window");
            persist(id, integration, record);
        }
        jdbc.update("UPDATE github_integrations SET last_received_at = CURRENT_TIMESTAMP WHERE id = ?", id);
    }

    private void persist(UUID id, Integration integration, Record record) {
        int changed = jdbc.update("""
                INSERT INTO deployment_records(id, workspace_id, service_id, service_name, integration_id, source, kind,
                    external_id, repository, title, branch, commit_sha, environment, status, conclusion, occurred_at)
                VALUES (?, ?, ?, ?, ?, 'GITHUB', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (integration_id, kind, external_id) DO UPDATE SET
                    status = EXCLUDED.status, conclusion = EXCLUDED.conclusion, occurred_at = EXCLUDED.occurred_at,
                    environment = EXCLUDED.environment, title = EXCLUDED.title, branch = EXCLUDED.branch, commit_sha = EXCLUDED.commit_sha
                WHERE deployment_records.occurred_at < EXCLUDED.occurred_at
                    OR (deployment_records.occurred_at = EXCLUDED.occurred_at AND deployment_records.status IN ('REQUESTED', 'QUEUED', 'IN_PROGRESS', 'PENDING'))
                """, UUID.randomUUID(), integration.workspace(), integration.service(), integration.serviceName(), id,
                record.kind(), record.externalId(), integration.repository(), record.title(), record.branch(), record.sha(),
                record.environment(), record.status(), record.conclusion(), Timestamp.from(record.time()));
        if (changed > 0) events.record(integration.workspace(), integration.service(), null,
                record.kind().equals("WORKFLOW") ? Type.GITHUB_WORKFLOW : Type.GITHUB_DEPLOYMENT,
                integration.repository(), record.status() + (record.conclusion() == null || record.conclusion().isEmpty() ? "" : " · " + record.conclusion()));
    }

    private JsonNode parse(byte[] body) {
        try {
            JsonNode payload = json.readTree(body);
            if (payload == null || !payload.isObject()) throw new IllegalArgumentException("Expected JSON object");
            return payload;
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid webhook JSON", exception);
        }
    }

    private static Record decode(String event, JsonNode payload) {
        try {
            if (event.equals("workflow_run")) {
                JsonNode run = payload.path("workflow_run");
                long attempt = Math.max(1, run.path("run_attempt").asLong());
                return new Record("WORKFLOW", id(run) + ":" + attempt, text(run, "name", 200), text(run, "head_branch", 200),
                        text(run, "head_sha", 64), null, status(run, "status"), status(run, "conclusion"), Instant.parse(run.path("updated_at").asText()));
            }
            JsonNode deployment = payload.path("deployment");
            boolean update = event.equals("deployment_status");
            JsonNode state = payload.path("deployment_status");
            return new Record("DEPLOYMENT", Long.toString(id(deployment)), "GitHub deployment", text(deployment, "ref", 200),
                    text(deployment, "sha", 64), text(deployment, "environment", 100), update ? status(state, "state") : "REQUESTED", null,
                    Instant.parse((update ? state : deployment).path("created_at").asText()));
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid webhook event fields", exception);
        }
    }

    private static long id(JsonNode node) {
        long id = node.path("id").asLong();
        if (id <= 0) throw new IllegalArgumentException("Invalid external identifier");
        return id;
    }

    private static String text(JsonNode node, String field, int max) {
        String value = node.path(field).isTextual() ? node.path(field).asText().replaceAll("[\\p{Cntrl}]", " ").strip() : "";
        return value.length() > max ? value.substring(0, max) : value;
    }

    private static String status(JsonNode node, String field) {
        String value = text(node, field, 32).toUpperCase(Locale.ROOT);
        if (!value.matches("[A-Z_]{0,32}")) throw new IllegalArgumentException("Invalid event status");
        return value;
    }

    private static String digest(byte[] body) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body)); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException("SHA-256 unavailable", exception); }
    }

    @Scheduled(initialDelay = 3_600_000, fixedDelay = 3_600_000)
    @Transactional
    public void prune() {
        jdbc.update("DELETE FROM github_deliveries WHERE received_at < CURRENT_TIMESTAMP - INTERVAL '30 days'");
        jdbc.update("DELETE FROM deployment_records WHERE occurred_at < CURRENT_TIMESTAMP - INTERVAL '90 days'");
    }
}
