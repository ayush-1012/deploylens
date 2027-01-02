package com.deploylens;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HttpTest extends IntegrationTest {

    @Test
    void healthIsUp() {
        var response = new Client(port).get("/readyz");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"");
        assertThat(new Client(port).get("/livez").statusCode()).isEqualTo(200);
    }

    @Test
    void actuatorIsOnlyOnTheManagementPort() {
        assertThat(new Client(port).get("/actuator/env").statusCode()).isIn(401, 403);
        assertThat(new Client(port).get("/actuator/metrics").statusCode()).isIn(401, 403);
        assertThat(new Client(managementPort).get("/actuator/metrics").statusCode()).isEqualTo(200);
        assertThat(new Client(managementPort).get("/actuator/env").statusCode()).isIn(401, 404);
    }

    @Test
    void versionDefaultsToDev() {
        var response = new Client(port).get("/api/version");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"name\":\"deploylens\",\"version\":\"dev\"}");
    }
}
