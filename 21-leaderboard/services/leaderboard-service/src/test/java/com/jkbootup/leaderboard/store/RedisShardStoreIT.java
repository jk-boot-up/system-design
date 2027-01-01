package com.jkbootup.leaderboard.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.leaderboard.core.Standing;
import com.jkbootup.leaderboard.store.ShardStore.Entry;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;

/** The same contract against two real Redis servers with two shards each. Run with: ./gradlew test -PwithContainers */
@Tag("containers")
@Timeout(120)
class RedisShardStoreIT extends ShardStoreContract {
    static final GenericContainer<?> A = redis(), B = redis();

    static {
        A.start();
        B.start();
    }

    static GenericContainer<?> redis() {
        return new GenericContainer<>("redis:8.4.8-alpine").withCommand("redis-server", "--save", "", "--appendonly", "no").withEnv("LC_ALL", "C").withExposedPorts(6379);
    }

    static String address(GenericContainer<?> r) { return r.getHost() + ":" + r.getMappedPort(6379); }

    static void cli(GenericContainer<?> r, String... command) {
        String[] all = new String[command.length + 1];
        all[0] = "redis-cli";
        System.arraycopy(command, 0, all, 1, command.length);
        try {
            r.execInContainer(all);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    ShardStore emptyStore() {
        cli(A, "FLUSHALL");
        cli(B, "FLUSHALL");
        ShardStore s = new RedisShardStore(List.of(address(A), address(B)), ROUTER, Duration.ofSeconds(2));
        for (int i = 0; i < 100 && s.reachable().size() < 4; i++) sleep(50);
        return s;
    }

    @Override
    void lose(int shard) {
        GenericContainer<?> r = shard % 2 == 0 ? A : B;
        for (String key : List.of("warm", "loading", "banned", day.id(), week.id())) cli(r, "DEL", "lb:{s" + shard + "}:" + key);
    }

    @AfterEach void close() { store.close(); }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { throw new IllegalStateException(e); }
    }

    @Test
    void aServerThatForgotTheScriptsGetsThemAgain() {
        store.raise("mira", List.of(new Entry(day, 5)));
        cli(A, "SCRIPT", "FLUSH");
        cli(B, "SCRIPT", "FLUSH");
        store.raise("mira", List.of(new Entry(day, 6)));
        assertThat(store.key(day, "mira")).hasValue(6);
    }

    @Test
    void sortedSetsDisappearAnHourAfterTheirBoardEnded() throws Exception {
        store.raise("mira", List.of(new Entry(day, 5)));
        int shard = ROUTER.shardOf("mira");
        String at = (shard % 2 == 0 ? A : B).execInContainer("redis-cli", "EXPIRETIME", "lb:{s" + shard + "}:" + day.id()).getStdout().strip();
        assertThat(Long.parseLong(at)).isEqualTo(day.end().getEpochSecond() + 3600);
    }

    @Test
    void aFrozenServerIsReportedWithinTheTimeoutAndUsedAgainAfterwards() {
        ShardStore quick = new RedisShardStore(List.of(address(A), address(B)), ROUTER, Duration.ofMillis(200));
        for (int i = 0; i < 100 && quick.reachable().size() < 4; i++) sleep(50);
        var docker = DockerClientFactory.instance().client();
        docker.pauseContainerCmd(B.getContainerId()).exec();
        try {
            long began = System.nanoTime();
            assertThatThrownBy(() -> quick.heads(day, 10)).isInstanceOf(BoardUnavailableException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(1));
            assertThat(quick.reachable()).containsExactlyInAnyOrder(0, 2);
        } finally {
            docker.unpauseContainerCmd(B.getContainerId()).exec();
        }
        for (int i = 0; i < 100 && quick.reachable().size() < 4; i++) sleep(50);
        assertThat(quick.heads(day, 10)).hasSize(4);
        quick.close();
    }

    @Test
    void aServerThatIsNotThereDoesNotStopTheStart() {
        try (ShardStore s = new RedisShardStore(List.of(address(A), "localhost:1"), ROUTER, Duration.ofMillis(200))) {
            for (int i = 0; i < 100 && s.reachable().isEmpty(); i++) sleep(50);
            assertThat(s.reachable()).containsExactlyInAnyOrder(0, 2);
            assertThatThrownBy(() -> s.around(day, new Standing("mira", 1), 1)).isInstanceOf(BoardUnavailableException.class);
        }
    }
}
