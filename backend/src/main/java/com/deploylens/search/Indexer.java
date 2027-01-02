package com.deploylens.search;

import com.deploylens.ai.AiModels;
import com.deploylens.ai.EmbeddingBudget;
import com.deploylens.core.Tenants;
import com.deploylens.events.RecordListener;
import com.deploylens.events.RecordStore;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Keeps the search index in step with records and documents. Running it twice gives the same result. */
@Service
public class Indexer implements RecordListener {

    // Caps what one source can cost to embed.
    private static final int MAX_RECORD_CHUNKS = 8;
    private static final int MAX_DOCUMENT_CHUNKS = 300;

    private final Tenants tenants;
    private final JdbcClient db;
    private final AiModels models;
    private final RecordStore records;
    private final EmbeddingBudget budget;

    Indexer(Tenants tenants, JdbcClient db, AiModels models, RecordStore records, EmbeddingBudget budget) {
        this.tenants = tenants;
        this.db = db;
        this.models = models;
        this.records = records;
        this.budget = budget;
    }

    @Override
    public void changed(UUID orgId, UUID recordId) {
        tenants.in(orgId, () -> records.find(recordId)).ifPresent(r -> {
            String header = r.kind().replace('_', ' ') + " in " + r.service() + ": " + r.title()
                    + (r.status() == null ? "" : " (" + r.status() + ")");
            replace(orgId, "records", "record_id", recordId,
                    Chunker.split(header + "\n" + r.body(), MAX_RECORD_CHUNKS));
        });
    }

    public void document(UUID orgId, UUID documentId, String name, String text) {
        replace(orgId, "documents", "document_id", documentId,
                Chunker.split(text, MAX_DOCUMENT_CHUNKS).stream().map(c -> name + "\n" + c).toList());
    }

    // table and column are constants from this class, never input.
    private void replace(UUID orgId, String table, String column, UUID sourceId, List<String> chunks) {
        // Embedding is a network call, so it happens before the transaction.
        budget.spend(orgId, chunks.size());
        List<String> vectors = chunks.stream().map(c -> vector(models.embed(c))).toList();
        tenants.run(orgId, () -> {
            // The lock serialises two workers indexing the same source.
            if (db.sql("select id from " + table + " where id = ? for update").param(sourceId)
                    .query(UUID.class).optional().isEmpty()) {
                return;
            }
            db.sql("delete from chunks where " + column + " = ?").param(sourceId).update();
            for (int i = 0; i < chunks.size(); i++) {
                db.sql("insert into chunks (org_id, " + column + ", ordinal, content, embedding)"
                                + " values (?, ?, ?, ?, cast(? as vector))")
                        .params(orgId, sourceId, i, chunks.get(i), vectors.get(i)).update();
            }
        });
    }

    static String vector(float[] values) {
        var text = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            text.append(i == 0 ? "" : ",").append(values[i]);
        }
        return text.append(']').toString();
    }
}
