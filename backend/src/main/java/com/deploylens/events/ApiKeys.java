package com.deploylens.events;

import com.deploylens.core.Tenants;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class ApiKeys {

    public record Key(UUID id, String name, String prefix, Instant createdAt, Instant revokedAt) {}

    /** The secret is returned once and never stored. */
    public record Created(UUID id, String key) {}

    private final Tenants tenants;
    private final JdbcClient db;
    private final SecureRandom random = new SecureRandom();

    ApiKeys(Tenants tenants, JdbcClient db) {
        this.tenants = tenants;
        this.db = db;
    }

    Created create(UUID orgId, String name) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String key = "dl_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        UUID id = tenants.in(orgId, () -> db.sql(
                "insert into api_keys (org_id, name, prefix, key_hash) values (?, ?, ?, ?) returning id")
                .params(orgId, name.strip(), key.substring(0, 8), sha256(key)).query(UUID.class).single());
        return new Created(id, key);
    }

    List<Key> list(UUID orgId) {
        return tenants.in(orgId, () -> db.sql(
                "select id, name, prefix, created_at, revoked_at from api_keys order by created_at desc")
                .query(Key.class).list());
    }

    void revoke(UUID orgId, UUID id) {
        tenants.run(orgId, () -> db.sql("update api_keys set revoked_at = now() where id = ? and revoked_at is null")
                .param(id).update());
    }

    Optional<UUID> organisationFor(String key) {
        return db.sql("select resolve_api_key(?) as org_id where resolve_api_key(?) is not null")
                .params(sha256(key), sha256(key)).query(UUID.class).optional();
    }

    public static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
