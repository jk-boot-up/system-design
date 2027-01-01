package com.jkbootup.locks.store;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

/**
 * What the lock protects: a table with the stock of each product. The {@code fence} column holds the highest token the row has seen, and one
 * comparison in each statement is all that fencing asks of a store.
 */
public final class StockStore implements AutoCloseable {
    private final Connection db;

    public StockStore(String url, String user, String password) throws SQLException {
        Properties p = new Properties();
        p.setProperty("user", user);
        p.setProperty("password", password);
        db = DriverManager.getConnection(url, p);
    }

    public void createTable() throws SQLException {
        try (Statement s = db.createStatement()) {
            s.execute("create table if not exists stock (item text primary key, quantity int not null, fence bigint not null default 0)");
        }
    }

    public void reset(String item, int quantity) throws SQLException {
        try (PreparedStatement s = db.prepareStatement(
                "insert into stock (item, quantity, fence) values (?, ?, 0) on conflict (item) do update set quantity = excluded.quantity, fence = 0")) {
            s.setString(1, item);
            s.setInt(2, quantity);
            s.executeUpdate();
        }
    }

    public int read(String item) throws SQLException {
        try (PreparedStatement s = db.prepareStatement("select quantity from stock where item = ?")) {
            s.setString(1, item);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) throw new SQLException("no such item: " + item);
                return r.getInt(1);
            }
        }
    }

    /** Trusts the lock alone. */
    public void write(String item, int quantity) throws SQLException {
        try (PreparedStatement s = db.prepareStatement("update stock set quantity = ? where item = ?")) {
            s.setInt(1, quantity);
            s.setString(2, item);
            s.executeUpdate();
        }
    }

    /**
     * Reads in order to write later, and raises the fence at once. If only the write carried the token, an old holder could still slip its write
     * between this read and the write that follows.
     */
    public int claim(String item, long token) throws SQLException {
        try (PreparedStatement s = db.prepareStatement("update stock set fence = ? where item = ? and fence <= ? returning quantity")) {
            s.setLong(1, token);
            s.setString(2, item);
            s.setLong(3, token);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) throw new StaleTokenException(item, token);
                return r.getInt(1);
            }
        }
    }

    public void write(String item, int quantity, long token) throws SQLException {
        try (PreparedStatement s = db.prepareStatement("update stock set quantity = ?, fence = ? where item = ? and fence <= ?")) {
            s.setInt(1, quantity);
            s.setLong(2, token);
            s.setString(3, item);
            s.setLong(4, token);
            if (s.executeUpdate() == 0) throw new StaleTokenException(item, token);
        }
    }

    @Override
    public void close() throws SQLException {
        db.close();
    }
}
