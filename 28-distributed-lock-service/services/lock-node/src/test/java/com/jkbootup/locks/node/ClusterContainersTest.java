package com.jkbootup.locks.node;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.dockerjava.api.DockerClient;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Five nodes in five containers, each a process of its own that can really be killed, frozen or unplugged. */
@Tag("containers")
@Timeout(180)
class ClusterContainersTest {
    private static final String S1 = "session-number-0001";
    private final DockerClient docker = DockerClientFactory.lazyClient();
    private Network network;
    private final Map<Integer, GenericContainer<?>> nodes = new TreeMap<>();
    private final Http http = new Http(() -> nodes.values().stream().map(ClusterContainersTest::url).toList());

    private static String url(GenericContainer<?> c) {
        return "http://127.0.0.1:" + c.getMappedPort(8080);
    }

    @BeforeEach
    void start() {
        network = Network.newNetwork();
        String peers = IntStream.rangeClosed(1, 5).mapToObj(i -> i + "=node-" + i + ":7000").collect(Collectors.joining(","));
        for (int i = 1; i <= 5; i++) {
            GenericContainer<?> c = new GenericContainer<>("eclipse-temurin:25-jre")
                    .withNetwork(network).withNetworkAliases("node-" + i).withExposedPorts(8080)
                    .withCopyFileToContainer(MountableFile.forHostPath(System.getProperty("node.lib")), "/app/lib")
                    .withEnv("LOCKS_NODE_ID", String.valueOf(i)).withEnv("LOCKS_PEERS", peers).withEnv("LOCKS_DATA", "/tmp/data")
                    .withEnv("LOCKS_PEER_SECRET", "a-secret-that-only-the-nodes-know-1").withEnv("LOCKS_CLIENT_TOKENS", "test:" + Http.TOKEN + ":*")
                    .withCommand("java", "-XX:+UseSerialGC", "-Xmx80m", "-cp", "/app/lib/*", "com.jkbootup.locks.node.NodeMain")
                    .withCreateContainerCmdModifier(m -> m.getHostConfig().withMemory(180L << 20))
                    // Docker may pick a host port on which another program already listens at 127.0.0.1; that program then answers instead of
                    // the node. Only a node says "up" here, and a new attempt gets a new port.
                    .waitingFor(Wait.forHttp("/health/live").forPort(8080).forResponsePredicate(r -> r.contains("up")).withStartupTimeout(Duration.ofSeconds(40)))
                    .withStartupAttempts(3);
            nodes.put(i, c);
        }
        nodes.values().parallelStream().forEach(GenericContainer::start);
    }

    @AfterEach
    void stop() {
        nodes.values().parallelStream().forEach(GenericContainer::stop);
        network.close();
    }

    private int idOf(String url) {
        return nodes.entrySet().stream().filter(e -> url(e.getValue()).equals(url)).findFirst().orElseThrow().getKey();
    }

    @Test
    void theLockSurvivesTwoKilledNodesAndAFrozenLeaderCannotSpeakForTheCluster() throws Exception {
        http.open(S1, 60_000);
        long token = http.acquire(S1, 1, "a", 0).body().path("token").asLong();

        String first = http.leader();
        GenericContainer<?> killed = nodes.remove(idOf(first));
        long start = System.nanoTime();
        docker.killContainerCmd(killed.getContainerId()).withSignal("SIGKILL").exec();
        assertEquals(token, http.acquire(S1, 1, "a", 0).body().path("token").asLong());
        System.out.println("containers: the next leader answered " + (System.nanoTime() - start) / 1_000_000 + " ms after the kill");

        String second = http.leader();
        GenericContainer<?> frozen = nodes.get(idOf(second));
        String frozenUrl = url(frozen);
        nodes.values().remove(frozen);
        docker.pauseContainerCmd(frozen.getContainerId()).exec();
        String third = http.leader();
        assertNotEquals(second, third);
        assertTrue(http.release(S1, "a", token).body().path("released").asBoolean(), "three of five still decide");
        docker.unpauseContainerCmd(frozen.getContainerId()).exec();
        Http.Answer late = http.send(frozenUrl, Http.TOKEN, "GET", "/v1/locks/a", null);
        assertTrue(late.status() == 421 || late.status() == 503, "the woken leader must not answer from its old table: " + late);
        killed.stop();
        frozen.stop();
    }

    @Test
    void aMajorityIsNeededForAnyAnswer() throws Exception {
        http.open(S1, 60_000);
        String leader = http.leader();
        List<Integer> others = nodes.keySet().stream().filter(i -> i != idOf(leader)).limit(3).toList();
        for (int i : others) docker.pauseContainerCmd(nodes.get(i).getContainerId()).exec();
        Http.Answer a = http.send(leader, Http.TOKEN, "POST", "/v1/locks/b/acquire", "{\"session\":\"" + S1 + "\",\"request\":1}");
        assertTrue(a.status() == 503 || a.status() == 421, a.toString());
        for (int i : others) docker.unpauseContainerCmd(nodes.get(i).getContainerId()).exec();
        assertEquals(200, http.acquire(S1, 1, "b", 0).status());
    }
}
