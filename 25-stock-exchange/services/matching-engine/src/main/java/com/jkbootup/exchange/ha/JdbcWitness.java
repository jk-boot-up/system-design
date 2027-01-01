package com.jkbootup.exchange.ha;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Properties;

/** The witness row in PostgreSQL. Each change is one conditional UPDATE, so of two nodes that act at the same moment exactly one succeeds. */
public final class JdbcWitness implements Witness {
    private final String url;
    private final Properties properties = new Properties();

    public JdbcWitness(String url, String user, String password) {
        this.url = url;
        properties.setProperty("user", user);
        properties.setProperty("password", password);
        properties.setProperty("connectTimeout", "2");
        properties.setProperty("socketTimeout", "2");
    }

    private interface Work<T> {
        T run(Connection c) throws SQLException;
    }

    /** A connection for each question: they come once in hours, and a kept connection would be dead exactly when it is needed. */
    private <T> T ask(Work<T> w) throws UnreachableException {
        try (Connection c = DriverManager.getConnection(url, properties)) {
            return w.run(c);
        } catch (SQLException e) {
            throw new UnreachableException(e);
        }
    }

    public void createTable() throws UnreachableException {
        ask(c -> {
            try (var s = c.createStatement()) {
                // The lock keeps two nodes that start together from colliding inside CREATE … IF NOT EXISTS.
                s.execute("""
                        BEGIN;
                        SELECT pg_advisory_xact_lock(25);
                        CREATE TABLE IF NOT EXISTS leadership (
                          only_row boolean PRIMARY KEY DEFAULT true CHECK (only_row),
                          epoch int NOT NULL CHECK (epoch > 0),
                          leader text NOT NULL,
                          in_sync boolean NOT NULL,
                          changed_at timestamptz NOT NULL DEFAULT now());
                        COMMIT;""");
            }
            return null;
        });
    }

    @Override
    public Seat read() throws UnreachableException {
        return ask(JdbcWitness::select);
    }

    private static Seat select(Connection c) throws SQLException {
        try (var s = c.createStatement(); ResultSet r = s.executeQuery("SELECT epoch, leader, in_sync FROM leadership")) {
            return r.next() ? new Seat(r.getInt(1), r.getString(2), r.getBoolean(3)) : null;
        }
    }

    @Override
    public Seat claimFirst(String node) throws UnreachableException {
        return ask(c -> {
            update(c, "INSERT INTO leadership (epoch, leader, in_sync) VALUES (1, ?, false) ON CONFLICT DO NOTHING", node);
            return select(c);
        });
    }

    @Override
    public boolean goSolo(int epoch, String leader) throws UnreachableException {
        return ask(c -> update(c, "UPDATE leadership SET in_sync = false, changed_at = now() WHERE epoch = ? AND leader = ?", epoch, leader) == 1);
    }

    @Override
    public boolean inSync(int epoch, String leader) throws UnreachableException {
        return ask(c -> update(c, "UPDATE leadership SET in_sync = true, changed_at = now() WHERE epoch = ? AND leader = ?", epoch, leader) == 1);
    }

    @Override
    public boolean promote(int fromEpoch, String node) throws UnreachableException {
        return ask(c -> update(c, """
                UPDATE leadership SET epoch = epoch + 1, leader = ?, in_sync = false, changed_at = now()
                WHERE epoch = ? AND in_sync""", node, fromEpoch) == 1);
    }

    private static int update(Connection c, String sql, Object... values) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) p.setObject(i + 1, values[i]);
            return p.executeUpdate();
        }
    }
}
