package com.deploylens.events;

import com.deploylens.core.Tenants;
import com.deploylens.jobs.Job;
import com.deploylens.jobs.JobHandler;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class EventProcessor implements JobHandler {

    private record Event(String type, String payload, boolean processed) {}

    private final Tenants tenants;
    private final JdbcClient db;
    private final JsonMapper json;
    private final RecordStore records;
    private final List<EventMapper> mappers;
    private final List<RecordListener> listeners;

    EventProcessor(Tenants tenants, JdbcClient db, JsonMapper json, RecordStore records,
                   List<EventMapper> mappers, List<RecordListener> listeners) {
        this.tenants = tenants;
        this.db = db;
        this.json = json;
        this.records = records;
        this.mappers = mappers;
        this.listeners = listeners;
    }

    @Override
    public String type() {
        return Job.EVENT;
    }

    @Override
    public void handle(Job job) {
        Optional<Event> found = tenants.in(job.orgId(), () -> db.sql(
                "select type, payload::text as payload, processed_at is not null as processed from inbound_events where id = ?")
                .param(job.id()).query(Event.class).optional());
        if (found.isEmpty()) {
            return; // the organisation was deleted
        }
        Event event = found.get();
        var payload = json.readTree(event.payload());
        var mapped = mappers.stream().filter(m -> m.supports(event.type())).findFirst()
                .map(m -> m.map(job.orgId(), event.type(), payload)).orElse(List.of());

        // Writing the records and marking the event done commit together. A repeat writes the same
        // values again, and listeners are safe to repeat, so a crash before they finish is recovered by the retry.
        List<UUID> changed = tenants.in(job.orgId(), () -> {
            var ids = mapped.stream().map(r -> records.upsert(job.orgId(), r)).flatMap(Optional::stream).toList();
            return ids;
        });
        changed.forEach(id -> listeners.forEach(l -> l.changed(job.orgId(), id)));
        tenants.run(job.orgId(), () -> db.sql(
                "update inbound_events set processed_at = coalesce(processed_at, now()) where id = ?")
                .param(job.id()).update());
    }
}
