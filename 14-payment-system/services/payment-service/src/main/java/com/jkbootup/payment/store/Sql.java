package com.jkbootup.payment.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/** Conversions between Java and PostgreSQL types. */
final class Sql {
    private Sql() {}
    static OffsetDateTime at(Instant i) { return i == null ? null : i.atOffset(ZoneOffset.UTC); }
    static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }
    static UUID uuid(ResultSet rs, String column) throws SQLException { return rs.getObject(column, UUID.class); }
}
