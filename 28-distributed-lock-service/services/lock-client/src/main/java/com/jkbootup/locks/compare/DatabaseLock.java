package com.jkbootup.locks.compare;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.OptionalLong;

/**
 * A lock as a row in PostgreSQL. It lasts and it has a token, at the price of a disk write for every step and of one database that must be up. The
 * row is kept after the release, because the counter in it must not start again.
 */
public final class DatabaseLock {
    private final Connection db;

    public DatabaseLock(Connection db) {
        this.db = db;
    }

    public static void createTable(Connection db) throws SQLException {
        try (Statement s = db.createStatement()) {
            s.execute("create table if not exists locks (name text primary key, holder text, until timestamptz not null, token bigint not null)");
        }
    }

    public OptionalLong acquire(String lock, String holder, long ttlMs) throws SQLException {
        try (PreparedStatement s = db.prepareStatement("""
                insert into locks (name, holder, until, token) values (?, ?, now() + ? * interval '1 millisecond', 1)
                on conflict (name) do update set holder = excluded.holder, until = excluded.until, token = locks.token + 1
                where locks.holder is null or locks.until < now() returning token""")) {
            s.setString(1, lock);
            s.setString(2, holder);
            s.setLong(3, ttlMs);
            try (ResultSet r = s.executeQuery()) {
                return r.next() ? OptionalLong.of(r.getLong(1)) : OptionalLong.empty();
            }
        }
    }

    public boolean release(String lock, long token) throws SQLException {
        try (PreparedStatement s = db.prepareStatement("update locks set holder = null where name = ? and token = ? and holder is not null")) {
            s.setString(1, lock);
            s.setLong(2, token);
            return s.executeUpdate() == 1;
        }
    }
}
