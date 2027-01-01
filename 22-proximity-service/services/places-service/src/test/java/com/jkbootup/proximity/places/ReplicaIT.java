package com.jkbootup.proximity.places;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

/** The index feed reads from a replica in a large installation. Does the horizon mean the same there? A real streaming replica answers. */
@Tag("containers")
@Timeout(120)
class ReplicaIT {
    @Test
    void theHorizonOnAReplicaAlsoWaitsForASlowTransactionOnThePrimary() throws Exception {
        try (Network net = Network.newNetwork();
             GenericContainer<?> primary = new GenericContainer<>("postgres:18.7-alpine").withNetwork(net).withNetworkAliases("primary").withExposedPorts(5432)
                 .withEnv("POSTGRES_HOST_AUTH_METHOD", "trust")
                 .withCopyToContainer(Transferable.of("echo 'host replication all all trust' >> \"$PGDATA/pg_hba.conf\"\n"), "/docker-entrypoint-initdb.d/replication.sh")
                 .waitingFor(Wait.forLogMessage(".*ready to accept connections.*\\n", 2));
             GenericContainer<?> replica = new GenericContainer<>("postgres:18.7-alpine").withNetwork(net).withExposedPorts(5432)
                 .withCreateContainerCmdModifier(c -> c.withUser("postgres").withEntrypoint("sh", "-c", "pg_basebackup -h primary -U postgres -D /tmp/copy -R -X stream && exec postgres -D /tmp/copy -c listen_addresses='*'"))
                 .waitingFor(Wait.forLogMessage(".*ready to accept read-only connections.*\\n", 1))) {
            primary.start();
            replica.start();
            try (Connection slow = open(primary); Connection fast = open(primary); Connection reader = open(replica)) {
                fast.createStatement().execute("CREATE TABLE t (name text, tx xid8 DEFAULT pg_current_xact_id())");
                until(reader, "SELECT to_regclass('t') IS NOT NULL");
                assertThat(one(reader, "SELECT pg_is_in_recovery()")).isEqualTo("t");
                long from = Long.parseLong(one(reader, "SELECT pg_snapshot_xmin(pg_current_snapshot())"));

                slow.setAutoCommit(false);
                slow.createStatement().execute("INSERT INTO t VALUES ('slow')");
                fast.createStatement().execute("INSERT INTO t VALUES ('fast')");
                until(reader, "SELECT count(*) = 1 FROM t");             // the replica has the fast row
                assertThat(finished(reader, from)).as("not handed out while the slow one runs").isEmpty();

                slow.commit();
                until(reader, "SELECT count(*) = 2 FROM t");
                until(reader, "SELECT pg_snapshot_xmin(pg_current_snapshot()) > (SELECT max(tx) FROM t)");
                assertThat(finished(reader, from)).isEqualTo("fast,slow");
            }
        }
    }

    private static String finished(Connection c, long from) throws SQLException {
        String s = one(c, "SELECT string_agg(name, ',' ORDER BY name) FROM t WHERE tx >= '" + from + "'::xid8 AND tx < pg_snapshot_xmin(pg_current_snapshot())");
        return s == null ? "" : s;
    }

    private static Connection open(GenericContainer<?> c) throws SQLException { return DriverManager.getConnection("jdbc:postgresql://" + c.getHost() + ":" + c.getMappedPort(5432) + "/postgres", "postgres", ""); }

    private static String one(Connection c, String sql) throws SQLException { try (ResultSet r = c.createStatement().executeQuery(sql)) { r.next(); return r.getString(1); } }

    private static void until(Connection c, String sql) throws InterruptedException {
        Until.await(Duration.ofSeconds(20), () -> { try { return "t".equals(one(c, sql)); } catch (SQLException e) { throw new IllegalStateException(e); } });
    }
}
