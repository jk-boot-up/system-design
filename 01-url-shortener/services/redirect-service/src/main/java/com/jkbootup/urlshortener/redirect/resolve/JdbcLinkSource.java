package com.jkbootup.urlshortener.redirect.resolve;

import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcLinkSource implements LinkSource {
    private final JdbcClient jdbc;

    JdbcLinkSource(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<LinkRow> find(String key) {
        return jdbc.sql("SELECT target, redirect_code, expires_at, deleted_at FROM links WHERE key = :key")
                .param("key", key)
                .query((rs, n) -> new LinkRow(rs.getString("target"), rs.getInt("redirect_code"),
                        instant(rs.getObject("expires_at", OffsetDateTime.class)), instant(rs.getObject("deleted_at", OffsetDateTime.class))))
                .optional();
    }

    private static java.time.Instant instant(OffsetDateTime t) {
        return t == null ? null : t.toInstant();
    }
}
