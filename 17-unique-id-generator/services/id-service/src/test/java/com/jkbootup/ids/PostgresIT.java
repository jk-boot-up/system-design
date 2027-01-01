package com.jkbootup.ids;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.ids.core.IdLayout;
import com.jkbootup.ids.core.IdRange;
import com.jkbootup.ids.core.SegmentAllocator.UnknownTagException;
import com.jkbootup.ids.lease.LeaseStore.Lease;
import com.jkbootup.ids.lease.PostgresLeaseStore;
import com.jkbootup.ids.series.PostgresSeriesStore;
import com.zaxxer.hikari.HikariDataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The SQL statements against a real PostgreSQL: the memory store of the unit tests only claims to follow the same rules. */
@Tag("containers")
@Timeout(60)
class PostgresIT {
    static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:18.7-alpine");
    static HikariDataSource pool;
    static JdbcClient jdbc;
    static PostgresLeaseStore leases;
    static PostgresSeriesStore series;

    @BeforeAll
    static void start() {
        DB.start();
        pool = new HikariDataSource();
        pool.setJdbcUrl(DB.getJdbcUrl());
        pool.setUsername(DB.getUsername());
        pool.setPassword(DB.getPassword());
        pool.setMaximumPoolSize(16);
        Flyway.configure().dataSource(pool).load().migrate();
        jdbc = JdbcClient.create(pool);
        leases = new PostgresLeaseStore(jdbc);
        series = new PostgresSeriesStore(jdbc);
    }

    @AfterAll
    static void stop() {
        pool.close();
        DB.stop();
    }

    @BeforeEach
    void clean() {
        jdbc.sql("UPDATE worker_lease SET reserved_until = 0, owner = NULL").update();
        jdbc.sql("DELETE FROM number_series").update();
    }

    static <T> List<T> together(int n, Callable<T> work) throws Exception {
        try (var pool = Executors.newFixedThreadPool(16)) {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) futures.add(pool.submit(work));
            List<T> out = new ArrayList<>();
            for (Future<T> f : futures) out.add(f.get());
            return out;
        }
    }

    @Test
    void aHundredNodesThatStartTogetherGetAHundredNumbers() throws Exception {
        List<Optional<Lease>> all = together(100, () -> leases.acquire("n", 60_000));
        assertThat(all).allMatch(Optional::isPresent);
        assertThat(all.stream().map(l -> l.get().worker()).distinct()).hasSize(100);
        assertThat(all).allSatisfy(l -> {
            assertThat(l.get().from()).isZero();
            assertThat(l.get().until() - l.get().storeNow()).isEqualTo(60_000);
        });
    }

    @Test
    void whenEveryNumberIsInUseTheNextNodeGetsNone() {
        jdbc.sql("UPDATE worker_lease SET reserved_until = 99999999999999").update();
        assertThat(leases.acquire("n", 60_000)).isEmpty();
        jdbc.sql("UPDATE worker_lease SET reserved_until = 5000 WHERE worker_id = 1023").update();
        Lease l = leases.acquire("n", 60_000).orElseThrow();
        assertThat(l.worker()).isEqualTo(IdLayout.WORKERS - 1);
        assertThat(l.from()).isEqualTo(5000);
    }

    @Test
    void theNumberThatRestedLongestIsTakenFirst() {
        jdbc.sql("UPDATE worker_lease SET reserved_until = 1000000 - worker_id").update();
        assertThat(leases.acquire("n", 60_000).orElseThrow().worker()).isEqualTo(1023);
    }

    @Test
    void aRenewalMovesTheEndForwardAndNeverBack() {
        Lease l = leases.acquire("n", 60_000).orElseThrow();
        assertThat(leases.renew(l.worker(), l.epoch(), 120_000).orElseThrow().until()).isGreaterThan(l.until());
        long far = leases.renew(l.worker(), l.epoch(), 600_000).orElseThrow().until();
        assertThat(leases.renew(l.worker(), l.epoch(), 1).orElseThrow().until()).isEqualTo(far);
    }

    @Test
    void afterATakeoverTheOldHolderCanNeitherRenewNorRelease() {
        Lease old = leases.acquire("old", 60_000).orElseThrow();
        jdbc.sql("UPDATE worker_lease SET reserved_until = 1 WHERE worker_id = :w").param("w", old.worker()).update();
        jdbc.sql("UPDATE worker_lease SET reserved_until = 99999999999999 WHERE worker_id <> :w").param("w", old.worker()).update();
        Lease taken = leases.acquire("new", 60_000).orElseThrow();
        assertThat(taken.worker()).isEqualTo(old.worker());
        assertThat(taken.epoch()).isEqualTo(old.epoch() + 1);
        assertThat(leases.renew(old.worker(), old.epoch(), 60_000)).isEmpty();
        leases.release(old.worker(), old.epoch(), 1);
        assertThat(leases.renew(taken.worker(), taken.epoch(), 60_000)).isPresent();
    }

    @Test
    void aReleaseGivesBackOnlyWhatWasNotUsed() {
        Lease l = leases.acquire("n", 60_000).orElseThrow();
        long lastUsed = l.storeNow() + 7;
        leases.release(l.worker(), l.epoch(), lastUsed);
        assertThat(jdbc.sql("SELECT reserved_until FROM worker_lease WHERE worker_id = :w").param("w", l.worker()).query(Long.class).single())
                .isEqualTo(lastUsed + 1);
        assertThat(leases.renew(l.worker(), l.epoch(), 60_000)).isEmpty();      // a renewal that was still on its way changes nothing
    }

    @Test
    void rangesTakenAtTheSameTimeAreSideBySide() throws Exception {
        series.create("orders", 1);
        List<IdRange> ranges = new ArrayList<>(together(200, () -> series.reserve("orders", 50)));
        ranges.sort((a, b) -> Long.compare(a.from(), b.from()));
        for (int i = 0; i < ranges.size(); i++) assertThat(ranges.get(i)).isEqualTo(new IdRange(1 + 50L * i, 51 + 50L * i));
    }

    @Test
    void creatingASeriesAgainDoesNotSetItBack() {
        assertThat(series.create("orders", 1000)).isTrue();
        series.reserve("orders", 50);
        assertThat(series.create("orders", 1)).isFalse();
        assertThat(series.reserve("orders", 50).from()).isEqualTo(1050);
        assertThatThrownBy(() -> series.reserve("ordres", 50)).isInstanceOf(UnknownTagException.class);
    }
}
