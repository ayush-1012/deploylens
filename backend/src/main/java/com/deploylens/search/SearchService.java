package com.deploylens.search;

import com.deploylens.ai.AiModels;
import com.deploylens.ai.EmbeddingBudget;
import com.deploylens.core.Tenants;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Hybrid search: exact words (full-text) and similarity (vectors), combined by reciprocal rank fusion.
 * Row-level security limits both to the caller's organisation.
 */
@Service
public class SearchService {

    public record Hit(String sourceType, UUID sourceId, String title, String content, String url,
                      Instant occurredAt, double score) {}

    private static final String SQL = """
            with input as (
              select cast(:vector as vector) as vector,
                     cast(replace(cast(plainto_tsquery('english', :query) as text), '&', '|') as tsquery) as words
            ), keyword as (
              select c.id, row_number() over (order by ts_rank_cd(c.tsv, i.words, 1) desc, c.id) as rank
              from chunks c, input i where c.tsv @@ i.words
              order by rank limit 40
            ), nearest as (
              select c.id, c.embedding <=> (select vector from input) as distance
              from chunks c order by c.embedding <=> (select vector from input) limit 40
            ), meaning as (
              select id, row_number() over (order by distance, id) as rank from nearest where distance < :maxDistance
            ), fused as (
              select id, coalesce(1.0 / (60 + keyword.rank), 0) + coalesce(1.0 / (60 + meaning.rank), 0) as score
              from keyword full outer join meaning using (id)
            ), best as (
              select distinct on (coalesce(c.record_id, c.document_id))
                     c.record_id, c.document_id, c.content, f.score
              from fused f join chunks c on c.id = f.id
              order by coalesce(c.record_id, c.document_id), f.score desc
            )
            select case when b.record_id is null then 'document' else r.kind end as source_type,
                   coalesce(b.record_id, b.document_id) as source_id,
                   coalesce(r.title, d.name) as title,
                   b.content, r.url,
                   coalesce(r.occurred_at, d.created_at) as occurred_at,
                   b.score
            from best b
            left join records r on r.id = b.record_id
            left join documents d on d.id = b.document_id
            order by b.score desc, occurred_at desc
            limit :limit""";

    private final Tenants tenants;
    private final JdbcClient db;
    private final AiModels models;
    private final double maxDistance;
    private final EmbeddingBudget budget;

    SearchService(Tenants tenants, JdbcClient db, AiModels models, EmbeddingBudget budget,
                  @Value("${app.search.max-distance}") double maxDistance) {
        this.tenants = tenants;
        this.db = db;
        this.models = models;
        this.maxDistance = maxDistance;
        this.budget = budget;
    }

    public List<Hit> search(UUID orgId, String query, int limit) {
        budget.spend(orgId, 1);
        String vector = Indexer.vector(models.embed(query));
        return tenants.in(orgId, () -> {
            // The index spans all organisations; keep scanning until enough of this one's rows are found.
            db.sql("set local hnsw.iterative_scan = 'relaxed_order'").update();
            return db.sql(SQL)
                    .param("vector", vector).param("query", query).param("maxDistance", maxDistance)
                    .param("limit", Math.clamp(limit, 1, 50))
                    .query(Hit.class).list();
        });
    }
}
