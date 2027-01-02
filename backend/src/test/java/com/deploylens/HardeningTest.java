package com.deploylens;

import static com.deploylens.Client.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.context.TestPropertySource;

/** Verification, reset and invitations, following the links in real emails. */
@TestPropertySource(properties = "app.email.require-verification=true")
class HardeningTest extends IntegrationTest {

    @Value("${test.mail.api}")
    String mail;

    private String emailedToken(String to, String path) {
        var api = new Client(0) {
            String get(String url, boolean absolute) {
                try {
                    return java.net.http.HttpClient.newHttpClient().send(
                            java.net.http.HttpRequest.newBuilder(java.net.URI.create(url)).build(),
                            java.net.http.HttpResponse.BodyHandlers.ofString()).body();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
        };
        var link = Pattern.compile("#/" + path + "/([A-Za-z0-9_-]+)");
        var found = new String[1];
        await().atMost(Duration.ofSeconds(20)).until(() -> {
            var messages = Client.JSON.readTree(api.get(mail + "/api/v1/search?query=to:" + to, true)).path("messages");
            for (var message : messages) {
                var text = Client.JSON.readTree(api.get(mail + "/api/v1/message/" + message.path("ID").asString(), true))
                        .path("Text").asString();
                var matcher = link.matcher(text);
                if (matcher.find()) {
                    found[0] = matcher.group(1);
                    return true;
                }
            }
            return false;
        });
        return found[0];
    }

    private Client login(String email, String password, int expected) {
        var client = new Client(port);
        client.get("/api/version");
        assertThat(client.post("/api/auth/login", Map.of("email", email, "password", password)).statusCode())
                .isEqualTo(expected);
        client.get("/api/me");
        return client;
    }

    private Client verified(String email, String organisation) {
        var client = Client.signedUp(port, email, organisation);
        assertThat(client.post("/api/auth/verify", Map.of("token", emailedToken(email, "verify"))).statusCode())
                .isEqualTo(204);
        return client;
    }

    @Test
    void unverifiedAccountsCannotSpendUntilTheEmailedLinkIsUsed() {
        var client = Client.signedUp(port, "new@verify.test", "Verify");
        assertThat(client.post("/api/keys", Map.of("name", "ci")).statusCode()).isEqualTo(403);
        assertThat(client.get("/api/search?q=x").statusCode()).isEqualTo(403);
        String token = emailedToken("new@verify.test", "verify");
        assertThat(client.post("/api/auth/verify", Map.of("token", token)).statusCode()).isEqualTo(204);
        assertThat(client.post("/api/auth/verify", Map.of("token", token)).statusCode()).isEqualTo(400);
        assertThat(client.post("/api/keys", Map.of("name", "ci")).statusCode()).isEqualTo(201);
    }

    @Test
    void passwordResetWorksOnceAndSignsOutOldSessions() {
        var old = verified("forgot@reset.test", "Reset");
        var anonymous = new Client(port);
        anonymous.get("/api/version");
        assertThat(anonymous.post("/api/auth/forgot", Map.of("email", "nobody@reset.test")).statusCode()).isEqualTo(202);
        assertThat(anonymous.post("/api/auth/forgot", Map.of("email", "forgot@reset.test")).statusCode()).isEqualTo(202);
        var reset = Map.of("token", emailedToken("forgot@reset.test", "reset"), "password", "a-brand-new-password");
        assertThat(anonymous.post("/api/auth/reset", reset).statusCode()).isEqualTo(204);
        assertThat(anonymous.post("/api/auth/reset", reset).statusCode()).isEqualTo(400);
        assertThat(old.get("/api/me").statusCode()).isEqualTo(401);
        login("forgot@reset.test", "correct-horse-battery", 401);
        login("forgot@reset.test", "a-brand-new-password", 200);
    }

    @Test
    void ownersInviteAndRemoveMembersAndMembersCannot() {
        var owner = verified("owner@team.test", "Team");
        var outsider = verified("owner@elsewhere.test", "Elsewhere");
        assertThat(owner.post("/api/team/invites", Map.of("email", "mia@team.test", "role", "MEMBER")).statusCode())
                .isEqualTo(202);
        var member = new Client(port);
        member.get("/api/version");
        var accept = Map.of("token", emailedToken("mia@team.test", "invite"), "password", "member-password-1");
        assertThat(member.post("/api/auth/invite", accept).statusCode()).isEqualTo(200);
        member.get("/api/me");
        assertThat(json(member.get("/api/me")).path("organisation").asString()).isEqualTo("Team");
        assertThat(member.post("/api/team/invites", Map.of("email", "x@team.test", "role", "OWNER")).statusCode())
                .isEqualTo(403);

        String memberId = null;
        String ownerId = null;
        for (var m : json(owner.get("/api/team")).path("members")) {
            if (m.path("email").asString().equals("mia@team.test")) {
                memberId = m.path("userId").asString();
            } else {
                ownerId = m.path("userId").asString();
            }
        }
        outsider.delete("/api/team/members/" + memberId, Map.of()); // another organisation: no effect
        assertThat(member.get("/api/me").statusCode()).isEqualTo(200);
        assertThat(owner.delete("/api/team/members/" + ownerId, Map.of()).statusCode()).isEqualTo(409);
        assertThat(owner.delete("/api/team/members/" + memberId, Map.of()).statusCode()).isEqualTo(204);
        assertThat(member.get("/api/me").statusCode()).isEqualTo(401);
        login("mia@team.test", "member-password-1", 401);
    }
}
