package com.deploylens;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/** Local stand-ins for SQS and S3, the same images Compose runs. */
@TestConfiguration(proxyBeanMethods = false)
class TestAws {

    @Bean
    GenericContainer<?> queue() {
        return new GenericContainer<>("softwaremill/elasticmq-native:1.7.1").withExposedPorts(9324)
                .withCopyFileToContainer(MountableFile.forClasspathResource("elasticmq-test.conf"), "/opt/elasticmq.conf")
                .waitingFor(Wait.forListeningPort());
    }

    @Bean
    GenericContainer<?> storage() {
        return new GenericContainer<>("adobe/s3mock:5.2.3").withExposedPorts(9090)
                .withEnv("COM_ADOBE_TESTING_S3MOCK_STORE_INITIAL_BUCKETS", "deploylens")
                .waitingFor(Wait.forListeningPort());
    }

    @Bean
    GenericContainer<?> mail() {
        return new GenericContainer<>("axllent/mailpit:v1.35.2").withExposedPorts(1025, 8025)
                .waitingFor(Wait.forListeningPort());
    }

    @Bean
    DynamicPropertyRegistrar awsProperties(GenericContainer<?> queue, GenericContainer<?> storage,
                                           GenericContainer<?> mail) {
        return registry -> {
            registry.add("spring.mail.host", () -> "localhost");
            registry.add("spring.mail.port", () -> mail.getMappedPort(1025));
            registry.add("test.mail.api", () -> "http://localhost:" + mail.getMappedPort(8025));
            String sqs = "http://localhost:" + queue.getMappedPort(9324);
            registry.add("app.aws.sqs-endpoint", () -> sqs);
            registry.add("app.queue.url", () -> sqs + "/000000000000/deploylens-jobs");
            registry.add("app.aws.s3-endpoint", () -> "http://localhost:" + storage.getMappedPort(9090));
        };
    }
}
