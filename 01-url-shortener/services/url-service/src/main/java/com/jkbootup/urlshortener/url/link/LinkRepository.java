package com.jkbootup.urlshortener.url.link;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class LinkRepository {
    private final JdbcClient jdbc;

    LinkRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @throws DuplicateKeyException when the key or the idempotency key already exists */
    public void insert(StoredLink l) {
        jdbc.sql("""
                INSERT INTO links (key, target, redirect_code, delete_token_hash, idempotency_key, created_at, expires_at)
                VALUES (:key, :target, :code, :hash, :idem, :created, :expires)""")
                .param("key", l.key()).param("target", l.target()).param("code", l.redirectCode())
                .param("hash", l.deleteTokenHash()).param("idem", l.idempotencyKey())
                .param("created", utc(l.createdAt())).param("expires", utc(l.expiresAt()))
                .update();
    }

    public Optional<StoredLink> findByKey(String key) {
        return jdbc.sql("SELECT * FROM links WHERE key = :key").param("key", key).query(LinkRepository::map).optional();
    }

    public Optional<StoredLink> findByIdempotencyKey(String idem) {
        return jdbc.sql("SELECT * FROM links WHERE idempotency_key = :idem").param("idem", idem).query(LinkRepository::map).optional();
    }

    /** Marks the link deleted; keeps the first deletion time when called again. */
    public void markDeleted(String key, Instant now) {
        jdbc.sql("UPDATE links SET deleted_at = COALESCE(deleted_at, :now) WHERE key = :key")
                .param("now", utc(now)).param("key", key).update();
    }

    private static OffsetDateTime utc(Instant i) {
        return i == null ? null : i.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, String col) throws SQLException {
        OffsetDateTime t = rs.getObject(col, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    private static StoredLink map(ResultSet rs, int row) throws SQLException {
        return new StoredLink(rs.getString("key"), rs.getString("target"), rs.getInt("redirect_code"),
                rs.getString("delete_token_hash"), rs.getString("idempotency_key"),
                instant(rs, "created_at"), instant(rs, "expires_at"), instant(rs, "deleted_at"));
    }
}
