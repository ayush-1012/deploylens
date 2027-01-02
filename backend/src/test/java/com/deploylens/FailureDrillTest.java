package com.deploylens;

import static com.deploylens.Client.json;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** A forced failure must be traceable from the response to the log, without leaking details. */
@ExtendWith(OutputCaptureExtension.class)
@Import(FailureDrillTest.Broken.class)
class FailureDrillTest extends IntegrationTest {

    @TestConfiguration(proxyBeanMethods = false)
    @Import(BrokenController.class)
    static class Broken {}

    @RestController
    static class BrokenController {
        @GetMapping("/api/test/boom")
        String boom() {
            throw new IllegalStateException("database password is hunter2");
        }
    }

    @Test
    void errorCanBeTracedByRequestId(CapturedOutput output) {
        var client = Client.signedUp(port, "drill@example.com", "Drill");
        var response = client.send(client.request("/api/test/boom").header("X-Request-Id", "drill-123").GET());

        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(json(response).path("requestId").asString()).isEqualTo("drill-123");
        assertThat(response.body()).doesNotContain("hunter2");
        assertThat(output.getAll()).contains("drill-123").contains("Unhandled error").contains("IllegalStateException");
    }
}
