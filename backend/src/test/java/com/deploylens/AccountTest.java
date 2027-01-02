package com.deploylens;

import static com.deploylens.Client.json;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class AccountTest extends IntegrationTest {

    @Test
    void signUpLogInAndLogOut() {
        var client = Client.signedUp(port, "Ada@Example.com", "Analytical");
        assertThat(json(client.get("/api/me")).path("organisation").asString()).isEqualTo("Analytical");

        assertThat(client.post("/api/auth/logout", Map.of()).statusCode()).isEqualTo(204);
        assertThat(client.get("/api/me").statusCode()).isEqualTo(401);

        client.get("/api/version");
        var login = client.post("/api/auth/login",
                Map.of("email", "ada@example.com", "password", "correct-horse-battery"));
        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(client.get("/api/me").statusCode()).isEqualTo(200);
    }

    @Test
    void passwordIsStoredHashed() {
        Client.signedUp(port, "hash@example.com", "Hash");
        assertThat(db.sql("select password_hash from users where email = 'hash@example.com'")
                .query(String.class).single()).startsWith("$2").doesNotContain("correct-horse");
    }

    @Test
    void rejectsWrongPasswordDuplicateEmailWeakPasswordAndMissingCsrfToken() {
        Client.signedUp(port, "bob@example.com", "Bob");
        var client = new Client(port);
        var signup = Map.of("email", "bob@example.com", "password", "correct-horse-battery", "organisation", "Other");
        assertThat(client.post("/api/auth/signup", signup).statusCode()).isIn(401, 403); // no CSRF token yet

        client.get("/api/version");
        assertThat(client.post("/api/auth/signup", signup).statusCode()).isEqualTo(409);
        assertThat(client.post("/api/auth/signup",
                Map.of("email", "c@example.com", "password", "short", "organisation", "C")).statusCode()).isEqualTo(400);
        assertThat(client.post("/api/auth/login",
                Map.of("email", "bob@example.com", "password", "wrong-password")).statusCode()).isEqualTo(401);
    }

    @Test
    void repeatedFailuresAreThrottled() {
        var client = new Client(port);
        client.get("/api/version");
        var login = Map.of("email", "nobody@example.com", "password", "wrong-password");
        for (int i = 0; i < 10; i++) {
            assertThat(client.post("/api/auth/login", login).statusCode()).isEqualTo(401);
        }
        assertThat(client.post("/api/auth/login", login).statusCode()).isEqualTo(429);
    }
}
