package com.deploylens.events;

import java.time.Instant;

/** One timeline entry. {@code kind}, {@code source} and {@code externalId} identify it. */
public record TimelineRecord(String kind, String source, String externalId, String service, String environment,
                             String status, String title, String body, String url, String ref,
                             Instant occurredAt, Instant updatedAt) {}
