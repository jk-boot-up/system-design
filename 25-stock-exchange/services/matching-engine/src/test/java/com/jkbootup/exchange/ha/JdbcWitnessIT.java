package com.jkbootup.exchange.ha;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.DriverManager;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The conditions of the witness on a real PostgreSQL, above all: two nodes act at the same moment and one of them wins. */
@Tag("containers")
@Timeout(60)
class JdbcWitnessIT {
    private static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:18.7-alpine");
    private static JdbcWitness w;

    @BeforeAll
    static void start() throws Exception {
        DB.start();
        w = new JdbcWitness(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword());
    }

    @AfterAll
    static void stop() {
        DB.stop();
    }

    @BeforeEach
    void empty() throws Exception {
        w.createTable();
        w.createTable();
        try (var c = DriverManager.getConnection(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword()); var s = c.createStatement()) {
            s.execute("TRUNCATE leadership");
        }
    }

    @Test
    void theFirstNodeGetsTheSeatAndTheSecondSeesIt() throws Exception {
        assertThat(w.read()).isNull();
        assertThat(w.claimFirst("a")).isEqualTo(new Witness.Seat(1, "a", false));
        assertThat(w.claimFirst("b")).isEqualTo(new Witness.Seat(1, "a", false));
    }

    @Test
    void onlyAStandbyInSyncMayTakeOverAndTheOldLeaderIsThenRefused() throws Exception {
        w.claimFirst("a");
        assertThat(w.promote(1, "b")).isFalse();
        assertThat(w.inSync(1, "a")).isTrue();
        assertThat(w.inSync(1, "a")).as("asking again is harmless").isTrue();
        assertThat(w.promote(1, "b")).isTrue();
        assertThat(w.read()).isEqualTo(new Witness.Seat(2, "b", false));
        assertThat(w.goSolo(1, "a")).isFalse();
        assertThat(w.inSync(1, "a")).isFalse();
        assertThat(w.promote(1, "c")).isFalse();
    }

    @Test
    void goingSoloAndTakingOverAtTheSameMomentHaveOneWinner() throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 40; round++) {
                empty();
                w.claimFirst("a");
                w.inSync(1, "a");
                List<Callable<Boolean>> both = List.of(() -> w.goSolo(1, "a"), () -> w.promote(1, "b"));
                var r = pool.invokeAll(both);
                assertThat(r.get(0).get() ^ r.get(1).get()).as("round %d", round).isTrue();
            }
        }
    }

    @Test
    void aDatabaseThatIsAwayIsReportedAndNotGuessed() {
        JdbcWitness lost = new JdbcWitness("jdbc:postgresql://localhost:1/exchange", "x", "x");
        assertThatThrownBy(lost::read).isInstanceOf(Witness.UnreachableException.class);
    }
}
