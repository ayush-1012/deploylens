package com.deploylens.investigate;

import com.deploylens.ai.AiModels;
import com.deploylens.core.ApiException;
import com.deploylens.core.Tenants;
import com.deploylens.events.RecordStore;
import com.deploylens.search.SearchService;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
public class InvestigationService {

    public record Evidence(int number, String type, UUID sourceId, String title, String excerpt, String url,
                           Instant occurredAt) {}

    public record Claim(String text, List<Integer> citations) {}

    public record Answer(boolean sufficient, List<Claim> claims, List<Evidence> evidence) {}

    public record Investigation(UUID id, String question, Answer answer, Instant createdAt) {}

    private static final Pattern CITATION = Pattern.compile("\\[(\\d{1,3})]");
    private static final Duration BEFORE_INCIDENT = Duration.ofHours(72);
    private static final int MAX_EVIDENCE = 15;
    private static final int EXCERPT = 1_500;

    private final Tenants tenants;
    private final JdbcClient db;
    private final AiModels models;
    private final SearchService search;
    private final RecordStore records;
    private final JsonMapper json;
    private final int perDay;
    private final int tokensPerDay;

    InvestigationService(Tenants tenants, JdbcClient db, AiModels models, SearchService search, RecordStore records,
                         JsonMapper json, @Value("${app.limits.investigations-per-day}") int perDay,
                         @Value("${app.limits.tokens-per-day}") int tokensPerDay) {
        this.tenants = tenants;
        this.db = db;
        this.models = models;
        this.search = search;
        this.records = records;
        this.json = json;
        this.perDay = perDay;
        this.tokensPerDay = tokensPerDay;
    }

    Investigation investigate(UUID orgId, String question, UUID incidentId) {
        RecordStore.Stored incident = incidentId == null ? null
                : tenants.in(orgId, () -> records.find(incidentId))
                        .filter(r -> r.kind().equals("incident"))
                        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "No such incident"));
        UUID id = reserve(orgId, question);
        boolean billed = false;
        try {
            List<Evidence> evidence = gather(orgId, question, incident);
            billed = !evidence.isEmpty();
            var completion = evidence.isEmpty() ? new AiModels.Completion("", 0, 0)
                    : models.answer(question, evidence.stream().map(e -> e.title() + "\n" + e.excerpt()).toList());
            List<Claim> claims = claims(completion.text(), evidence.size());
            Answer answer = new Answer(!claims.isEmpty(), claims, evidence);
            tenants.run(orgId, () -> db.sql(
                    "update investigations set answer = cast(? as jsonb), input_tokens = ?, output_tokens = ? where id = ?")
                    .params(json.writeValueAsString(answer), completion.inputTokens(), completion.outputTokens(), id)
                    .update());
            return new Investigation(id, question, answer, Instant.now());
        } catch (RuntimeException e) {
            // A failed model call may still be charged, so it keeps counting against the limit.
            if (!billed) {
                tenants.run(orgId, () -> db.sql("delete from investigations where id = ?").param(id).update());
            }
            throw e;
        }
    }

    /** Counts the investigation before doing the expensive work, so parallel requests cannot exceed the limit. */
    private UUID reserve(UUID orgId, String question) {
        return tenants.in(orgId, () -> {
            db.sql("select pg_advisory_xact_lock(hashtext(?))::text").param(orgId.toString()).query(String.class).single();
            record Used(long count, long tokens) {}
            Used used = db.sql("""
                    select count(*) as count, coalesce(sum(input_tokens + output_tokens), 0) as tokens
                    from investigations where created_at > now() - interval '24 hours'""")
                    .query(Used.class).single();
            if (used.count() >= perDay || used.tokens() >= tokensPerDay) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Daily investigation limit reached");
            }
            return db.sql("insert into investigations (org_id, question, answer) values (?, ?, '{}') returning id")
                    .params(orgId, question).query(UUID.class).single();
        });
    }

    /** For an incident: what changed in that service shortly before it. Then whatever search finds. */
    private List<Evidence> gather(UUID orgId, String question, RecordStore.Stored incident) {
        Map<UUID, Evidence> found = new LinkedHashMap<>();
        String query = question;
        if (incident != null) {
            add(found, incident);
            query = question + " " + incident.title();
            var from = Timestamp.from(incident.occurredAt().minus(BEFORE_INCIDENT));
            var to = Timestamp.from(incident.occurredAt().plus(Duration.ofHours(1)));
            tenants.in(orgId, () -> db.sql("""
                    select id, kind, source, external_id, service, environment, status, title, body, url, ref, occurred_at
                    from records
                    where lower(service) = lower(?) and kind <> 'incident' and occurred_at between ? and ?
                    order by (kind = 'deployment') desc, occurred_at desc limit 9""")
                    .params(incident.service(), from, to).query(RecordStore.Stored.class).list())
                    .forEach(r -> add(found, r));
        }
        for (var hit : search.search(orgId, query, 8)) {
            if (found.size() >= MAX_EVIDENCE) {
                break;
            }
            found.putIfAbsent(hit.sourceId(), new Evidence(found.size() + 1, hit.sourceType(), hit.sourceId(),
                    hit.title(), excerpt(hit.content()), hit.url(), hit.occurredAt()));
        }
        return new ArrayList<>(found.values());
    }

    private void add(Map<UUID, Evidence> found, RecordStore.Stored r) {
        String details = r.kind().replace('_', ' ') + " in " + r.service()
                + (r.status() == null ? "" : ", status " + r.status()) + ", at " + r.occurredAt() + "\n" + r.body();
        found.putIfAbsent(r.id(), new Evidence(found.size() + 1, r.kind(), r.id(), r.title(), excerpt(details),
                r.url(), r.occurredAt()));
    }

    private static String excerpt(String text) {
        return text.length() <= EXCERPT ? text : text.substring(0, EXCERPT);
    }

    /** Keeps only lines that cite evidence that exists. Whatever the model says without a source is dropped. */
    static List<Claim> claims(String text, int evidenceCount) {
        List<Claim> claims = new ArrayList<>();
        for (String line : text.split("\\R")) {
            var matcher = CITATION.matcher(line);
            var cited = new ArrayList<Integer>();
            while (matcher.find()) {
                int number = Integer.parseInt(matcher.group(1));
                if (number >= 1 && number <= evidenceCount && !cited.contains(number)) {
                    cited.add(number);
                }
            }
            String claim = CITATION.matcher(line).replaceAll("").replaceFirst("^\\s*([-*]|\\d+\\.)\\s+", "").strip();
            if (!cited.isEmpty() && !claim.isEmpty()) {
                claims.add(new Claim(claim, cited));
            }
        }
        return claims;
    }

    List<Investigation> recent(UUID orgId) {
        record Row(UUID id, String question, String answer, Instant createdAt) {}
        return tenants.in(orgId, () -> db.sql("""
                select id, question, answer::text as answer, created_at from investigations
                where answer <> '{}' order by created_at desc limit 20""").query(Row.class).list())
                .stream().map(r -> new Investigation(r.id(), r.question(), json.readValue(r.answer(), Answer.class),
                        r.createdAt())).toList();
    }
}
