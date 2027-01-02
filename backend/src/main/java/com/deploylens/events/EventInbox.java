package com.deploylens.events;

import com.deploylens.core.Tenants;
import com.deploylens.jobs.Job;
import com.deploylens.jobs.JobQueue;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Stores what arrives, then queues it. A repeated delivery is stored once. */
@Service
public class EventInbox {

    private static final Logger log = LoggerFactory.getLogger(EventInbox.class);

    private final Tenants tenants;
    private final JdbcClient db;
    private final JobQueue queue;

    EventInbox(Tenants tenants, JdbcClient db, JobQueue queue) {
        this.tenants = tenants;
        this.db = db;
        this.queue = queue;
    }

    public void accept(UUID orgId, String deliveryId, String type, String json) {
        UUID pending = tenants.in(orgId, () -> db.sql("""
                insert into inbound_events (org_id, delivery_id, type, payload) values (?, ?, ?, cast(? as jsonb))
                on conflict (org_id, delivery_id) do nothing returning id""")
                .params(orgId, deliveryId, type, json).query(UUID.class).optional()
                .or(() -> db.sql("select id from inbound_events where delivery_id = ? and processed_at is null")
                        .param(deliveryId).query(UUID.class).optional())
                .orElse(null));
        if (pending == null) {
            return; // already processed
        }
        try {
            queue.send(new Job(Job.EVENT, orgId, pending));
        } catch (RuntimeException e) {
            // It is stored; the worker's sweep will queue it again.
            log.error("Could not queue event {}", pending, e);
            tenants.run(orgId, () -> db.sql("update inbound_events set queued_at = null where id = ?")
                    .param(pending).update());
        }
    }
}
