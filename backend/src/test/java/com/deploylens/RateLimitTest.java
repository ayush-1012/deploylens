package com.deploylens;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "app.rate-limit.per-minute=5")
class RateLimitTest extends IntegrationTest {

    @Test
    void anAddressThatCallsTooFastIsToldToWait() {
        var client = new Client(port);
        int refused = 0;
        for (int i = 0; i < 12; i++) {
            refused += client.get("/api/version").statusCode() == 429 ? 1 : 0;
        }
        assertThat(refused).isBetween(2, 7); // the minute may turn over part way
    }
}
