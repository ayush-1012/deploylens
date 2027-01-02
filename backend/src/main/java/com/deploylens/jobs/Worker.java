package com.deploylens.jobs;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import tools.jackson.databind.json.JsonMapper;

/**
 * Takes jobs from the queue. A message is deleted only after its handler succeeds; otherwise the
 * queue redelivers it and, after too many attempts, moves it to the dead-letter queue.
 */
@Component
@EnableScheduling
@ConditionalOnBooleanProperty("app.worker.enabled")
class Worker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(Worker.class);

    private final SqsClient sqs;
    private final JsonMapper json;
    private final JdbcClient db;
    private final JobQueue queue;
    private final MeterRegistry metrics;
    private final Map<String, JobHandler> handlers;
    private final String url;
    private final int waitSeconds;
    private volatile boolean running;
    private Thread thread;

    Worker(SqsClient sqs, JsonMapper json, JdbcClient db, JobQueue queue, MeterRegistry metrics,
           List<JobHandler> handlers, @Value("${app.queue.url}") String url,
           @Value("${app.queue.wait-seconds}") int waitSeconds) {
        this.sqs = sqs;
        this.json = json;
        this.db = db;
        this.queue = queue;
        this.metrics = metrics;
        this.handlers = handlers.stream().collect(Collectors.toMap(JobHandler::type, Function.identity()));
        this.url = url;
        this.waitSeconds = waitSeconds;
    }

    private void poll() {
        while (running) {
            try {
                sqs.receiveMessage(r -> r.queueUrl(url).maxNumberOfMessages(1).waitTimeSeconds(waitSeconds))
                        .messages().forEach(this::process);
            } catch (RuntimeException e) {
                if (running) {
                    log.error("Could not read from the queue", e);
                    pause();
                }
            }
        }
    }

    private void process(Message message) {
        MDC.put("requestId", "job-" + message.messageId());
        try {
            Job job = json.readValue(message.body(), Job.class);
            JobHandler handler = handlers.get(job.type());
            if (handler == null) {
                throw new IllegalStateException("Unknown job type " + job.type());
            }
            handler.handle(job);
            sqs.deleteMessage(d -> d.queueUrl(url).receiptHandle(message.receiptHandle()));
            metrics.counter("deploylens.jobs", "type", job.type(), "result", "ok").increment();
        } catch (Exception e) {
            log.error("Job failed; the queue will retry it", e);
            metrics.counter("deploylens.jobs", "type", "unknown", "result", "failed").increment();
        } finally {
            MDC.remove("requestId");
        }
    }

    /** Re-queues work that was stored but never processed, for example because sending failed. */
    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
    void requeueStale() {
        db.sql("select type, org_id, id from stale_jobs()").query(Job.class).list().forEach(queue::send);
    }

    private void pause() {
        try {
            Thread.sleep(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void start() {
        running = true;
        thread = Thread.ofPlatform().name("worker").start(this::poll);
    }

    @Override
    public void stop() {
        running = false;
        try {
            thread.join((waitSeconds + 20) * 1000L); // let the current job finish
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
