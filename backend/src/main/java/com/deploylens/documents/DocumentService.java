package com.deploylens.documents;

import com.deploylens.core.ApiException;
import com.deploylens.core.Tenants;
import com.deploylens.jobs.Job;
import com.deploylens.jobs.JobHandler;
import com.deploylens.jobs.JobQueue;
import com.deploylens.search.Indexer;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

@Service
public class DocumentService implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(DocumentService.class);
    // What the indexer can take in whole; a larger file would be searchable only in part.
    private static final int MAX_BYTES = 380 * 1024;

    public record Document(UUID id, String name, long sizeBytes, String status, Instant createdAt) {}

    private static final Set<String> TYPES = Set.of("md", "markdown", "txt", "log", "json", "yaml", "yml");
    private static final int MAX_DOCUMENTS = 500;

    private record Stored(String name, String s3Key) {}

    private final Tenants tenants;
    private final JdbcClient db;
    private final S3Client s3;
    private final JobQueue queue;
    private final Indexer indexer;
    private final String bucket;

    DocumentService(Tenants tenants, JdbcClient db, S3Client s3, JobQueue queue, Indexer indexer,
                    @Value("${app.documents.bucket}") String bucket) {
        this.tenants = tenants;
        this.db = db;
        this.s3 = s3;
        this.queue = queue;
        this.indexer = indexer;
        this.bucket = bucket;
    }

    Document upload(UUID orgId, String filename, byte[] content) {
        String name = filename == null ? "" : filename.replaceAll("^.*[/\\\\]", "").replaceAll("\\p{Cntrl}", "").strip();
        if (name.isEmpty() || name.length() > 200
                || !TYPES.contains(name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Upload a text file: " + String.join(", ", TYPES.stream().sorted().toList()));
        }
        if (content.length > MAX_BYTES) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "Files can be up to 380 KB");
        }
        if (content.length == 0 || !isText(content)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The file is empty or is not UTF-8 text");
        }
        if (tenants.in(orgId, () -> db.sql("select count(*) from documents").query(Integer.class).single()) >= MAX_DOCUMENTS) {
            throw new ApiException(HttpStatus.CONFLICT, "Document limit reached");
        }
        UUID id = UUID.randomUUID();
        String key = orgId + "/" + id; // never built from the file name
        s3.putObject(r -> r.bucket(bucket).key(key), RequestBody.fromBytes(content));
        Document document = tenants.in(orgId, () -> db.sql("""
                insert into documents (id, org_id, name, size_bytes, s3_key) values (?, ?, ?, ?, ?)
                returning id, name, size_bytes, status, created_at""")
                .params(id, orgId, name, content.length, key).query(Document.class).single());
        try {
            queue.send(new Job(Job.DOCUMENT, orgId, id));
        } catch (RuntimeException e) {
            log.error("Could not queue document {}", id, e); // the sweep picks it up
            tenants.run(orgId, () -> db.sql("update documents set queued_at = null where id = ?").param(id).update());
        }
        return document;
    }

    private static boolean isText(byte[] content) {
        for (byte b : content) {
            if (b == 0) {
                return false;
            }
        }
        try {
            StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    List<Document> list(UUID orgId) {
        return tenants.in(orgId, () -> db.sql(
                "select id, name, size_bytes, status, created_at from documents order by created_at desc")
                .query(Document.class).list());
    }

    private Optional<Stored> find(UUID orgId, UUID id) {
        return tenants.in(orgId, () -> db.sql("select name, s3_key from documents where id = ?")
                .param(id).query(Stored.class).optional());
    }

    String content(UUID orgId, UUID id) {
        Stored document = find(orgId, id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "No such document"));
        return read(document.s3Key());
    }

    void delete(UUID orgId, UUID id) {
        find(orgId, id).ifPresent(document -> {
            s3.deleteObject(r -> r.bucket(bucket).key(document.s3Key()));
            tenants.run(orgId, () -> db.sql("delete from documents where id = ?").param(id).update());
        });
    }

    /** Removes every file of an organisation, including any left by a failed upload. */
    public void deleteAll(UUID orgId) {
        s3.listObjectsV2Paginator(r -> r.bucket(bucket).prefix(orgId + "/")).contents()
                .forEach(object -> s3.deleteObject(r -> r.bucket(bucket).key(object.key())));
    }

    private String read(String key) {
        return s3.getObjectAsBytes(r -> r.bucket(bucket).key(key)).asUtf8String();
    }

    @Override
    public String type() {
        return Job.DOCUMENT;
    }

    @Override
    public void handle(Job job) {
        find(job.orgId(), job.id()).ifPresent(document -> {
            try {
                indexer.document(job.orgId(), job.id(), document.name(), read(document.s3Key()));
                setStatus(job, "INDEXED");
            } catch (RuntimeException e) {
                setStatus(job, "FAILED");
                throw e; // the queue retries
            }
        });
    }

    private void setStatus(Job job, String status) {
        tenants.run(job.orgId(), () -> db.sql("update documents set status = ? where id = ?")
                .params(status, job.id()).update());
    }
}
