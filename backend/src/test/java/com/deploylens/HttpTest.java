package com.deploylens;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HttpTest extends IntegrationTest {

    @Test
    void healthIsUp() {
        var response = new Client(port).get("/actuator/health");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"");
    }

    @Test
    void environmentIsNotExposed() {
        assertThat(new Client(port).get("/actuator/env").statusCode()).isEqualTo(401);
    }

    @Test
    void versionDefaultsToDev() {
        var response = new Client(port).get("/api/version");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"name\":\"deploylens\",\"version\":\"dev\"}");
    }
}
