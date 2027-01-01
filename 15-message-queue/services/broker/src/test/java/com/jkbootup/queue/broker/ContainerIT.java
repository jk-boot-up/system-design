package com.jkbootup.queue.broker;

import static com.jkbootup.queue.broker.TestCluster.until;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.PortBinding;
import com.jkbootup.queue.cli.Trial;
import com.jkbootup.queue.client.ClusterClient;
import com.jkbootup.queue.client.Producer;
import com.jkbootup.queue.cluster.ClusterView.PartitionState;
import com.jkbootup.queue.cluster.TopicRequest;
import com.jkbootup.queue.log.LogConfig;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/**
 * The same promises with separate processes on Linux, killed and frozen from outside. Two things only this can show: a process that dies without
 * any chance to clean up, and a leader that is frozen, replaced, and wakes up still believing that it leads.
 */
@Tag("containers")
@Timeout(value = 3, unit = TimeUnit.MINUTES)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ContainerIT {
    private static final String CLIENT = TestCluster.CLIENT;
    private static final String BROKERS = "localhost:20551,localhost:20552,localhost:20553";
    private static final Network NETWORK = Network.newNetwork();
    private static final Map<Integer, GenericContainer<?>> NODES = new TreeMap<>();

    private static GenericContainer<?> node(String alias, Map<String, String> env) {
        return new GenericContainer<>("eclipse-temurin:25-jre").withNetwork(NETWORK).withNetworkAliases(alias)
                .withCopyFileToContainer(MountableFile.forHostPath(System.getProperty("queue.dist")), "/app")
                .withEnv(Map.of("QUEUE_CLIENT_SECRET", CLIENT, "QUEUE_CLUSTER_SECRET", TestCluster.INTERNAL, "QUEUE_ADMIN_TOKEN", "admin-token-for-tests", "JAVA_OPTS", "-Xmx96m -XX:+UseSerialGC", "QUEUE_BROKER_SESSION_MS", "2000",
                        "QUEUE_PREFER_FIRST_AFTER_MS", "0"))
                .withEnv(env).withExposedPorts(9092, 8080).withCommand("sh", "/app/bin/queue", "node").waitingFor(Wait.forHttp("/health/live").forPort(8080));
    }

    private static GenericContainer<?> broker(int id) {
        int port = 20550 + id;
        var n = node("broker-" + id, Map.of("QUEUE_ID", "" + id, "QUEUE_HOST", "broker-" + id, "QUEUE_EXTERNAL_HOST", "localhost", "QUEUE_EXTERNAL_PORT", "" + port));
        // The address that clients get must be known before the start, so this port is fixed.
        n.withCreateContainerCmdModifier(cmd -> {
            HostConfig h = cmd.getHostConfig();
            h.getPortBindings().add(PortBinding.parse("127.0.0.1:" + port + ":9092"));
        });
        return n;
    }

    @BeforeAll
    static void start() {
        NODES.put(0, node("controller", Map.of("QUEUE_ROLE", "controller")));
        for (int i = 1; i <= 3; i++) NODES.put(i, broker(i));
        NODES.values().forEach(GenericContainer::start);
    }

    @AfterAll
    static void stop() {
        NODES.values().forEach(GenericContainer::stop);
        NETWORK.close();
    }

    private static PartitionState state(ClusterClient c, String topic) {
        try {
            return c.refresh().partition(topic, 0).orElseThrow();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static CompletableFuture<Trial.Result> trial(String topic, long millis, Producer.Options options) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return Trial.run(BROKERS, CLIENT, topic, millis, 20, 1000, options);
            } catch (InterruptedException e) {
                throw new CompletionException(e);
            }
        }, r -> Thread.ofPlatform().start(r));
    }

    private static void create(ClusterClient c, String topic) {
        until("three brokers", () -> {
            try {
                return c.refresh().nodes().stream().filter(n -> n.alive()).count() == 3;
            } catch (IOException e) {
                return false;
            }
        });
        c.createTopic(new TopicRequest(topic, 1, 3, 2, LogConfig.DEFAULT.withSegmentBytes(1 << 20)));
    }

    private static void inSyncAgain(ClusterClient c, String topic, int returned) {
        long from = System.nanoTime();
        until("broker " + returned + " in sync again", () -> state(c, topic).inSync().size() == 3);
        System.out.printf("broker %d in sync again %d ms after the last message%n", returned, (System.nanoTime() - from) / 1_000_000);
    }

    private static void assertKept(Trial.Result r) {
        System.out.println(r);
        assertTrue(r.confirmed() > 1000, r.toString());
        assertEquals(List.of(0L, 0L, 0L, 0L), List.of(r.failed(), r.lost(), r.repeated(), r.disordered()), r.toString());
    }

    @Test
    void aKilledLeaderLosesNothingAndRecoversItsLog() throws Exception {
        try (var c = new ClusterClient(BROKERS, CLIENT)) {
            create(c, "killed");
            var trial = trial("killed", 9000, Producer.Options.DEFAULT);
            Thread.sleep(2000);
            int leader = state(c, "killed").leader();
            var docker = NODES.get(leader).getDockerClient();
            docker.killContainerCmd(NODES.get(leader).getContainerId()).withSignal("KILL").exec();
            until("a new leader", () -> state(c, "killed").leader() > 0 && state(c, "killed").leader() != leader);
            docker.startContainerCmd(NODES.get(leader).getContainerId()).exec();
            assertKept(trial.join());
            inSyncAgain(c, "killed", leader);
        }
    }

    @Test
    void aFrozenLeaderIsReplacedAndGivesUpWhenItWakes() throws Exception {
        try (var c = new ClusterClient(BROKERS, CLIENT)) {
            create(c, "frozen");
            var trial = trial("frozen", 10_000, Producer.Options.DEFAULT);
            Thread.sleep(2000);
            int leader = state(c, "frozen").leader();
            var docker = NODES.get(leader).getDockerClient();
            docker.pauseContainerCmd(NODES.get(leader).getContainerId()).exec();
            until("a new leader", () -> state(c, "frozen").leader() != leader);
            Thread.sleep(1500);
            docker.unpauseContainerCmd(NODES.get(leader).getContainerId()).exec();
            assertKept(trial.join());
            inSyncAgain(c, "frozen", leader);
        }
    }

    /**
     * Broker 3 is replaced by one with an empty disk of 24 MB. Writing must fail there, and the broker must stop rather than go on with holes.
     * Runs last: afterwards broker 3 is gone for good, because 35 MB never fit.
     */
    @Test
    @Order(Integer.MAX_VALUE)
    void aFullDiskStopsOneBrokerAndNotTheTopic() throws Exception {
        NODES.get(3).stop();
        NODES.put(3, broker(3).withTmpFs(Map.of("/data", "size=24m")));
        NODES.get(3).start();
        try (var c = new ClusterClient(BROKERS, CLIENT); var p = new Producer(c, Producer.Options.DEFAULT)) {
            create(c, "large");
            byte[] value = new byte[10_000];
            for (int i = 0; i < 3500; i++) p.send("large", null, value);
            p.flush();
            brokerThreeStops();
            assertEquals(3500, Trial.readAll(BROKERS, CLIENT, "large").size());
            until("two in sync", () -> Set.copyOf(state(c, "large").inSync()).equals(Set.of(1, 2)));
            // Started again, its memory disk is empty: it copies until the disk is full and stops again, and the topic does not notice.
            NODES.get(3).getDockerClient().startContainerCmd(NODES.get(3).getContainerId()).exec();
            brokerThreeStops();
            assertEquals(3500, Trial.readAll(BROKERS, CLIENT, "large").size());
        }
    }

    private static void brokerThreeStops() {
        until("broker 3 stops", () -> !NODES.get(3).isRunning());
        assertEquals(74L, NODES.get(3).getCurrentContainerInfo().getState().getExitCodeLong());
    }
}
