package com.deploylens.events;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** All methods must run inside {@code Tenants.in}. */
@Repository
public class RecordStore {

    public record Stored(UUID id, String kind, String source, String externalId, String service, String environment,
                         String status, String title, String body, String url, String ref, Instant occurredAt) {}

    static final int MAX_BODY = 20_000;
    private static final String COLUMNS =
            "id, kind, source, external_id, service, environment, status, title, body, url, ref, occurred_at";

    private final JdbcClient db;

    RecordStore(JdbcClient db) {
        this.db = db;
    }

    /** Inserts or updates. An event older than what is stored changes nothing, so order does not matter. */
    public Optional<UUID> upsert(UUID orgId, TimelineRecord r) {
        return db.sql("""
                insert into records (org_id, kind, source, external_id, service, environment, status, title, body,
                                     url, ref, occurred_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (org_id, kind, source, external_id) do update set
                    service = excluded.service, environment = excluded.environment, status = excluded.status,
                    title = excluded.title,
                    body = case when excluded.body = '' then records.body else excluded.body end,
                    url = excluded.url, ref = excluded.ref, occurred_at = excluded.occurred_at,
                    updated_at = excluded.updated_at
                where records.updated_at <= excluded.updated_at
                returning id""")
                .params(orgId, r.kind(), r.source(), r.externalId(), r.service(), r.environment(), r.status(),
                        cut(r.title(), 500), cut(r.body(), MAX_BODY), r.url(), r.ref(),
                        Timestamp.from(r.occurredAt()), Timestamp.from(r.updatedAt()))
                .query(UUID.class).optional();
    }

    public List<Stored> latest(String kind, int limit) {
        // Lists do not show bodies, and they can be large.
        return db.sql("select " + COLUMNS.replace("body", "'' as body") + " from records where (cast(? as text) is null or kind = ?)"
                        + " order by occurred_at desc limit ?")
                .params(kind, kind, Math.clamp(limit, 1, 200)).query(Stored.class).list();
    }

    public Optional<Stored> find(UUID id) {
        return db.sql("select " + COLUMNS + " from records where id = ?").param(id).query(Stored.class).optional();
    }

    private static String cut(String text, int max) {
        return text == null ? "" : text.length() <= max ? text : text.substring(0, max);
    }
}
