package com.deploylens.events;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
class ApiEventMapper implements EventMapper {

    @Override
    public boolean supports(String type) {
        return type.equals("api");
    }

    @Override
    public List<TimelineRecord> map(UUID orgId, String type, JsonNode e) {
        Instant occurred = Instant.parse(e.path("occurredAt").asString(""));
        String updated = text(e, "updatedAt");
        return List.of(new TimelineRecord(e.path("type").asString(""), "api", e.path("externalId").asString(""),
                e.path("service").asString(""), text(e, "environment"), text(e, "status"),
                e.path("title").asString(""), e.path("description").asString(""), text(e, "url"), text(e, "version"),
                occurred, updated == null ? Instant.now() : Instant.parse(updated)));
    }

    private static String text(JsonNode node, String field) {
        String value = node.path(field).asString("");
        return value.isEmpty() ? null : value;
    }
}
