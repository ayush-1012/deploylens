package com.deploylens.jobs;

import java.util.UUID;

/** A queue message. It carries identifiers only; the data stays in the database. */
public record Job(String type, UUID orgId, UUID id) {

    public static final String EVENT = "event";
    public static final String DOCUMENT = "document";
    public static final String BACKFILL = "backfill";
}
