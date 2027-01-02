package com.deploylens;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "app.limits.investigations-per-day=2")
class UsageLimitTest extends IntegrationTest {

    @Test
    void investigationsStopAtTheDailyLimit() {
        var client = Client.signedUp(port, "limit@usage.test", "Limit");
        var question = Map.of("question", "anything");
        assertThat(client.post("/api/investigations", question).statusCode()).isEqualTo(200);
        assertThat(client.post("/api/investigations", question).statusCode()).isEqualTo(200);
        assertThat(client.post("/api/investigations", question).statusCode()).isEqualTo(429);
    }
}
