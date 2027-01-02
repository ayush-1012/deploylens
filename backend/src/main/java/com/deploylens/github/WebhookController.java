package com.deploylens.github;

import com.deploylens.core.ApiException;
import com.deploylens.core.Tenants;
import com.deploylens.events.EventInbox;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RestController
class WebhookController {

    private static final int MAX_PAYLOAD = 2 * 1024 * 1024;

    private final GitHubProperties github;
    private final JsonMapper json;
    private final JdbcClient db;
    private final Tenants tenants;
    private final EventInbox inbox;

    WebhookController(GitHubProperties github, JsonMapper json, JdbcClient db, Tenants tenants, EventInbox inbox) {
        this.github = github;
        this.json = json;
        this.db = db;
        this.tenants = tenants;
        this.inbox = inbox;
    }

    // The raw bytes are needed: the signature covers exactly what was sent.
    @PostMapping("/api/webhooks/github")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> receive(@RequestHeader(value = "X-Hub-Signature-256", defaultValue = "") String signature,
                                @RequestHeader(value = "X-GitHub-Event", defaultValue = "") String event,
                                @RequestHeader(value = "X-GitHub-Delivery", defaultValue = "") String delivery,
                                HttpServletRequest request) throws IOException {
        // Reads no more than the limit, however much is sent.
        byte[] body = request.getInputStream().readNBytes(MAX_PAYLOAD + 1);
        if (body.length > MAX_PAYLOAD) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "Payload too large");
        }
        if (!signedByGitHub(body, signature)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Bad signature");
        }
        JsonNode payload = json.readTree(body);
        long installation = payload.path("installation").path("id").asLong(0);
        if (event.equals("installation") && payload.path("action").asString("").equals("deleted")) {
            for (JsonNode repository : payload.path("repositories")) {
                String name = repository.path("full_name").asString("");
                organisationFor(installation, name).ifPresent(org -> tenants.run(org, () -> db.sql(
                        "delete from repositories where lower(full_name) = lower(?)").param(name).update()));
            }
            return Map.of("status", "accepted");
        }
        var organisation = organisationFor(installation, payload.path("repository").path("full_name").asString(""));
        if (organisation.isEmpty() || delivery.isBlank()) {
            return Map.of("status", "ignored");
        }
        inbox.accept(organisation.get(), "github:" + delivery, "github:" + event,
                new String(body, StandardCharsets.UTF_8));
        return Map.of("status", "accepted");
    }

    private Optional<UUID> organisationFor(long installation, String repository) {
        return db.sql("select o from (select resolve_repository(?, ?) as o) r where o is not null")
                .params(installation, repository).query(UUID.class).optional();
    }

    private boolean signedByGitHub(byte[] body, String signature) {
        if (github.webhookSecret().isBlank()) {
            return false;
        }
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(github.webhookSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String expected = "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
            // Constant-time, so the signature cannot be guessed byte by byte.
            return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                    signature.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
