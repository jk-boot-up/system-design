package com.jkbootup.cache.node;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.cache.node.Membership.Address;
import java.net.ServerSocket;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.Testcontainers;
import org.testcontainers.containers.GenericContainer;

/** Our own client and our own server could share a mistake in the protocol. The official Redis tools have never seen our code. */
@Timeout(120)
@Tag("containers")
class RedisClientIT {
    private static final String PASSWORD = "a-password-for-the-tests";
    private static GenericContainer<?> tools;
    private static CacheNode node;
    private static int port;

    @BeforeAll
    static void start() throws Exception {
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        node = new CacheNode(new NodeConfig("cache-1", "localhost", port, 0, List.of(new Address("cache-1", "localhost", port)), PASSWORD, 32 << 20, 4,
                "TINY_LFU", 2000, 500, 200, Membership.Settings.DEFAULT));
        for (int i = 0; i < 200 && !node.view().serving(); i++) Thread.sleep(50);
        Testcontainers.exposeHostPorts(port);
        tools = new GenericContainer<>("redis:8.4.8-alpine").withCommand("sleep", "300")
                .withCreateContainerCmdModifier(c -> c.getHostConfig().withMemory(64L << 20)).withAccessToHost(true);
        tools.start();
    }

    @AfterAll
    static void stop() {
        if (tools != null) tools.stop();
        if (node != null) node.close();
    }

    private static String cli(String... command) throws Exception {
        String[] all = new String[8 + command.length];
        System.arraycopy(new String[]{"redis-cli", "-h", "host.testcontainers.internal", "-p", Integer.toString(port), "--no-auth-warning", "-a", PASSWORD},
                0, all, 0, 8);
        System.arraycopy(command, 0, all, 8, command.length);
        return tools.execInContainer(all).getStdout().trim();
    }

    @Test
    void redisCliCanReadWriteAndDelete() throws Exception {
        assertThat(cli("PING")).isEqualTo("PONG");
        assertThat(cli("SET", "greeting", "hello", "EX", "60")).isEqualTo("OK");
        assertThat(cli("GET", "greeting")).isEqualTo("hello");
        assertThat(Long.parseLong(cli("PTTL", "greeting"))).isBetween(50_000L, 60_000L);
        assertThat(cli("DEL", "greeting")).isEqualTo("1");
        assertThat(cli("GET", "greeting")).isEmpty();
        assertThat(cli("FLUSHALL")).contains("ERR unknown command");
    }

    @Test
    void redisBenchmarkRunsWithPipelinesOfSixteen() throws Exception {
        var r = tools.execInContainer("redis-benchmark", "-h", "host.testcontainers.internal", "-p", Integer.toString(port), "-a", PASSWORD, "-t", "set,get",
                "-n", "20000", "-c", "20", "-P", "16", "-r", "1000", "-d", "100", "-q");
        assertThat(r.getExitCode()).as(r.getStderr()).isZero();
        assertThat(r.getStdout()).contains("SET").contains("GET").contains("requests per second");
        assertThat(node.store.size()).isGreaterThan(900);
    }
}
