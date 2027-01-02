package com.deploylens.jobs;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.json.JsonMapper;

@Component
public class JobQueue {

    private final SqsClient sqs;
    private final JsonMapper json;
    private final String url;

    JobQueue(SqsClient sqs, JsonMapper json, @Value("${app.queue.url}") String url) {
        this.sqs = sqs;
        this.json = json;
        this.url = url;
    }

    public void send(Job job) {
        sqs.sendMessage(m -> m.queueUrl(url).messageBody(json.writeValueAsString(job)));
    }
}
