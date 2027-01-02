package com.deploylens;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {"app.limits.investigations-per-day=2", "app.limits.embeddings-per-day=3"})
class UsageLimitTest extends IntegrationTest {

    @Test
    void searchesStopAtTheEmbeddingAllowance() {
        var client = Client.signedUp(port, "embed@usage.test", "Embed");
        for (int i = 0; i < 3; i++) {
            assertThat(client.get("/api/search?q=anything").statusCode()).isEqualTo(200);
        }
        assertThat(client.get("/api/search?q=anything").statusCode()).isEqualTo(429);
    }

    @Test
    void investigationsStopAtTheDailyLimit() {
        var client = Client.signedUp(port, "limit@usage.test", "Limit");
        var question = Map.of("question", "anything");
        assertThat(client.post("/api/investigations", question).statusCode()).isEqualTo(200);
        assertThat(client.post("/api/investigations", question).statusCode()).isEqualTo(200);
        assertThat(client.post("/api/investigations", question).statusCode()).isEqualTo(429);
    }
}
