package com.deploylens.core;

import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * In AWS, credentials come from the task role. Setting an endpoint points a client at a local
 * stand-in, which gets dummy credentials so that real ones are never sent to it.
 */
@Configuration
class AwsConfig {

    private final Region region;

    AwsConfig(@Value("${app.aws.region}") String region) {
        this.region = Region.of(region);
    }

    @Bean
    SqsClient sqs(@Value("${app.aws.sqs-endpoint}") String endpoint) {
        return configure(SqsClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder()), endpoint).build();
    }

    @Bean
    S3Client s3(@Value("${app.aws.s3-endpoint}") String endpoint) {
        var builder = S3Client.builder().httpClientBuilder(UrlConnectionHttpClient.builder())
                .forcePathStyle(!endpoint.isBlank());
        return configure(builder, endpoint).build();
    }

    private <B extends AwsClientBuilder<B, ?>> B configure(B builder, String endpoint) {
        builder.region(region);
        if (!endpoint.isBlank()) {
            builder.endpointOverride(URI.create(endpoint))
                    .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local")));
        }
        return builder;
    }
}
