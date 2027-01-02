package com.deploylens.ai;

import com.deploylens.core.ApiException;
import com.deploylens.core.Tenants;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Counts embeddings before they are made, so one organisation cannot run up an unlimited bill. */
@Component
public class EmbeddingBudget {

    private final Tenants tenants;
    private final JdbcClient db;
    private final int perDay;

    EmbeddingBudget(Tenants tenants, JdbcClient db, @Value("${app.limits.embeddings-per-day}") int perDay) {
        this.tenants = tenants;
        this.db = db;
        this.perDay = perDay;
    }

    public void spend(UUID orgId, int count) {
        tenants.run(orgId, () -> {
            int used = db.sql("""
                    insert into usage (org_id, day, embeddings) values (?, current_date, ?)
                    on conflict (org_id, day) do update set embeddings = usage.embeddings + excluded.embeddings
                    returning embeddings""").params(orgId, count).query(Integer.class).single();
            if (used > perDay) {
                // Rolls the count back with the transaction.
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Daily indexing and search limit reached");
            }
        });
    }
}
