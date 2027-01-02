package com.deploylens;

import static com.deploylens.Client.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.deploylens.core.Tenants;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import software.amazon.awssdk.services.sqs.SqsClient;

class IngestionTest extends IntegrationTest {

    @Autowired
    Tenants tenants;
    @Autowired
    SqsClient sqs;
    @Value("${app.queue.url}")
    String queueUrl;

    private static String apiKey(Client client) {
        return json(client.post("/api/keys", Map.of("name", "ci"))).path("key").asString();
    }

    private HttpResponse<String> postEvent(String key, String status, String updatedAt) {
        var client = new Client(port);
        var body = Map.of("type", "incident", "externalId", "INC-1", "service", "checkout", "status", status,
                "title", "Checkout errors", "occurredAt", "2027-01-01T10:00:00Z", "updatedAt", updatedAt);
        return client.send(client.request("/api/v1/events").header("Authorization", "Bearer " + key)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Client.JSON.writeValueAsString(body))));
    }

    private HttpResponse<String> webhook(String delivery, String event, String body, String secret) {
        var client = new Client(port);
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String signature = "sha256=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
            return client.send(client.request("/api/webhooks/github").header("Content-Type", "application/json")
                    .header("X-GitHub-Event", event).header("X-GitHub-Delivery", delivery)
                    .header("X-Hub-Signature-256", signature).POST(HttpRequest.BodyPublishers.ofString(body)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String pullRequest(String repository, String title, String updatedAt) {
        return """
                {"installation":{"id":77},"repository":{"name":"shop","full_name":"%s"},
                 "pull_request":{"number":5,"title":"%s","state":"open","created_at":"2027-01-01T08:00:00Z",
                   "updated_at":"%s","head":{"ref":"fix"}}}""".formatted(repository, title, updatedAt);
    }

    private void awaitTitle(Client client, String title) {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(client.get("/api/records").body()).contains(title));
    }

    @Test
    void apiEventsUpdateInOrderAndRevokedKeysStopWorking() {
        var client = Client.signedUp(port, "events@ingest.test", "Events");
        var created = json(client.post("/api/keys", Map.of("name", "ci")));
        String key = created.path("key").asString();

        assertThat(postEvent("not-a-key", "open", "2027-01-01T10:00:00Z").statusCode()).isEqualTo(401);
        assertThat(postEvent(key, "resolved", "2027-01-01T11:00:00Z").statusCode()).isEqualTo(202);
        awaitTitle(client, "resolved");
        assertThat(postEvent(key, "open", "2027-01-01T10:00:00Z").statusCode()).isEqualTo(202); // late arrival
        assertThat(postEvent(key, "resolved", "2027-01-01T11:00:00Z").statusCode()).isEqualTo(202); // duplicate

        UUID org = UUID.fromString(json(client.get("/api/me")).path("orgId").asString());
        await().atMost(Duration.ofSeconds(20)).until(() -> tenants.in(org, () -> db.sql(
                "select count(*) from inbound_events where processed_at is null").query(Integer.class).single()) == 0);
        var timeline = json(client.get("/api/records"));
        assertThat(timeline.size()).isEqualTo(1);
        assertThat(timeline.get(0).path("status").asString()).isEqualTo("resolved");

        assertThat(client.delete("/api/keys/" + created.path("id").asString(), Map.of()).statusCode()).isEqualTo(204);
        assertThat(postEvent(key, "open", "2027-01-01T12:00:00Z").statusCode()).isEqualTo(401);
    }

    @Test
    void webhooksAreVerifiedRoutedAndDeduplicated() {
        var client = Client.signedUp(port, "hooks@ingest.test", "Hooks");
        UUID org = UUID.fromString(json(client.get("/api/me")).path("orgId").asString());
        tenants.run(org, () -> db.sql(
                "insert into repositories (org_id, installation_id, full_name) values (?, 77, 'acme/shop')")
                .param(org).update());

        String newer = pullRequest("acme/shop", "Newer title", "2027-01-01T10:00:00Z");
        assertThat(webhook("d1", "pull_request", newer, "wrong-secret").statusCode()).isEqualTo(401);
        assertThat(json(webhook("d1", "pull_request", newer, "test-webhook-secret")).path("status").asString())
                .isEqualTo("accepted");
        awaitTitle(client, "Newer title");
        webhook("d1", "pull_request", newer, "test-webhook-secret");
        webhook("d2", "pull_request", pullRequest("acme/shop", "Older title", "2027-01-01T09:00:00Z"),
                "test-webhook-secret");
        await().atMost(Duration.ofSeconds(20)).until(() -> tenants.in(org, () -> db.sql(
                "select count(*) from inbound_events where processed_at is not null").query(Integer.class).single()) == 2);
        var timeline = json(client.get("/api/records"));
        assertThat(timeline.size()).isEqualTo(1);
        assertThat(timeline.get(0).path("title").asString()).isEqualTo("Newer title");

        assertThat(json(webhook("d3", "pull_request", pullRequest("someone/else", "x", "2027-01-01T10:00:00Z"),
                "test-webhook-secret")).path("status").asString()).isEqualTo("ignored");
    }

    @Test
    void withoutATimestampARepeatedStateIsNotMistakenForADuplicate() {
        var client = Client.signedUp(port, "flap@ingest.test", "Flap");
        String key = apiKey(client);
        for (String status : new String[] {"firing", "resolved", "firing"}) {
            var api = new Client(port);
            var body = Map.of("type", "incident", "externalId", "F-1", "service", "checkout", "status", status,
                    "title", "Flapping", "occurredAt", "2027-01-01T10:00:00Z");
            assertThat(api.send(api.request("/api/v1/events").header("Authorization", "Bearer " + key)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(Client.JSON.writeValueAsString(body)))).statusCode())
                    .isEqualTo(202);
            await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(
                    json(client.get("/api/records")).path(0).path("status").asString("")).isEqualTo(status));
        }
    }

    @Test
    void aMergeMovesThePullRequestToTheMergeTime() {
        var client = Client.signedUp(port, "merge@ingest.test", "Merge");
        UUID org = UUID.fromString(json(client.get("/api/me")).path("orgId").asString());
        tenants.run(org, () -> db.sql(
                "insert into repositories (org_id, installation_id, full_name) values (?, 77, 'merge/shop')")
                .param(org).update());
        webhook("m1", "pull_request", pullRequest("merge/shop", "Change", "2027-01-01T08:00:00Z"), "test-webhook-secret");
        awaitTitle(client, "Change");
        String merged = pullRequest("merge/shop", "Change", "2027-01-09T08:00:00Z")
                .replace("\"state\":\"open\"", "\"state\":\"closed\",\"merged_at\":\"2027-01-09T08:00:00Z\"");
        webhook("m2", "pull_request", merged, "test-webhook-secret");
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(
                json(client.get("/api/records")).path(0).path("occurredAt").asString()).startsWith("2027-01-09"));
    }

    @Test
    void oversizedBodiesAreRefused() {
        assertThat(webhook("big", "push", "x".repeat(3 * 1024 * 1024), "test-webhook-secret").statusCode())
                .isEqualTo(413);
        var api = new Client(port);
        assertThat(api.send(api.request("/api/v1/events").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("x".repeat(400 * 1024)))).statusCode()).isEqualTo(413);
    }

    @Test
    void lostMessagesAreRequeuedOnceNotOnEverySweep() {
        var client = Client.signedUp(port, "sweep@ingest.test", "Sweep");
        UUID org = UUID.fromString(json(client.get("/api/me")).path("orgId").asString());
        tenants.run(org, () -> db.sql("""
                insert into inbound_events (org_id, delivery_id, type, payload, received_at, queued_at)
                values (?, 'lost', 'unknown', '{}', now() - interval '10 minutes', null)""").param(org).update());
        String sweep = "select count(*) from stale_jobs() where org_id = '" + org + "'";
        assertThat(db.sql(sweep).query(Integer.class).single()).isEqualTo(1);
        assertThat(db.sql(sweep).query(Integer.class).single()).isZero();
    }

    @Test
    void aJobThatKeepsFailingEndsInTheDeadLetterQueue() {
        sqs.sendMessage(m -> m.queueUrl(queueUrl).messageBody("not a job"));
        await().atMost(Duration.ofSeconds(30)).until(() -> !sqs.receiveMessage(
                r -> r.queueUrl(queueUrl + "-dlq").waitTimeSeconds(1)).messages().isEmpty());
    }
}
