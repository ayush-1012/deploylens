package com.deploylens.events;

import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Turns a stored payload into timeline records. May call out to the network, so it runs outside a transaction. */
public interface EventMapper {

    boolean supports(String type);

    List<TimelineRecord> map(UUID orgId, String type, JsonNode payload);
}
