package com.deploylens;

import static com.deploylens.Client.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Connect and backfill against a stand-in for GitHub. */
class GitHubConnectTest extends IntegrationTest {

    private static final HttpServer GITHUB = fakeGitHub();

    private static HttpServer fakeGitHub() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            var answers = Map.of(
                    "/login/oauth/access_token", "{\"access_token\":\"user-token\"}",
                    "/user/installations", "{\"installations\":[{\"id\":501}]}",
                    "/user/installations/501/repositories", "{\"repositories\":[{\"full_name\":\"octo/billing\",\"permissions\":{\"admin\":true}},"
                            + "{\"full_name\":\"acme/read-only\",\"permissions\":{\"admin\":false}}]}",
                    "/app/installations/501/access_tokens", "{\"token\":\"installation-token\"}",
                    "/repos/octo/billing/commits", """
                            [{"sha":"abc123","html_url":"https://github.com/octo/billing/commit/abc123",
                              "commit":{"message":"Lower the payment timeout","committer":{"date":"2027-01-01T09:00:00Z"}}}]""",
                    "/repos/octo/billing/commits/abc123",
                    "{\"files\":[{\"filename\":\"pay.yml\",\"patch\":\"-timeout: 30\\n+timeout: 3\"}]}",
                    "/repos/octo/billing/pulls", "[]",
                    "/repos/octo/billing/actions/runs", "{\"workflow_runs\":[]}");
            server.createContext("/", exchange -> {
                String body = answers.get(exchange.getRequestURI().getPath());
                byte[] bytes = (body == null ? "{}" : body).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(body == null ? 404 : 200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** GitHub hands out PKCS#1 keys, so the test uses one: the inside of Java's PKCS#8 encoding. */
    private static String pkcs1Key() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            byte[] pkcs8 = generator.generateKeyPair().getPrivate().getEncoded();
            return "-----BEGIN RSA PRIVATE KEY-----\n"
                    + Base64.getMimeEncoder().encodeToString(Arrays.copyOfRange(pkcs8, 26, pkcs8.length))
                    + "\n-----END RSA PRIVATE KEY-----";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void github(DynamicPropertyRegistry registry) {
        String url = "http://127.0.0.1:" + GITHUB.getAddress().getPort();
        String key = pkcs1Key();
        registry.add("app.github.api-url", () -> url);
        registry.add("app.github.web-url", () -> url);
        registry.add("app.github.app-slug", () -> "deploylens-test");
        registry.add("app.github.app-id", () -> "1");
        registry.add("app.github.client-id", () -> "client");
        registry.add("app.github.client-secret", () -> "secret");
        registry.add("app.github.private-key", () -> key);
    }

    @AfterAll
    static void stop() {
        GITHUB.stop(0);
    }

    @Test
    void connectsOnlyInstallationsTheUserOwnsAndBackfillsHistory() {
        var client = Client.signedUp(port, "owner@github.test", "Octo");
        String url = json(client.get("/api/github/connect")).path("url").asString();
        String state = url.substring(url.indexOf("state=") + 6);

        assertThat(client.get("/api/github/callback?installation_id=501&code=c&state=forged").statusCode())
                .isEqualTo(403);
        assertThat(client.get("/api/github/callback?installation_id=999&code=c&state=" + state).statusCode())
                .isEqualTo(403);

        String second = json(client.get("/api/github/connect")).path("url").asString();
        state = second.substring(second.indexOf("state=") + 6);
        assertThat(client.get("/api/github/callback?installation_id=501&code=c&state=" + state).statusCode())
                .isEqualTo(302);

        assertThat(client.get("/api/repositories").body()).contains("octo/billing").doesNotContain("acme/read-only");
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(client.get("/api/search?q=payment+timeout").body())
                        .contains("Lower the payment timeout").contains("+timeout: 3"));
    }
}
