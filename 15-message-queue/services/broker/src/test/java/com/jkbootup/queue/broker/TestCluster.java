package com.jkbootup.queue.broker;

import com.jkbootup.queue.client.ClusterClient;
import com.jkbootup.queue.cluster.ClusterView;
import com.jkbootup.queue.cluster.Controller;
import com.jkbootup.queue.cluster.TopicRequest;
import com.jkbootup.queue.log.LogConfig;
import com.jkbootup.queue.net.Secrets;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Clock;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;

/** A real cluster in one process: real sockets, real files, short timeouts. */
final class TestCluster implements AutoCloseable {
    static final String CLIENT = "client-secret-for-tests", INTERNAL = "cluster-secret-for-tests";
    static final Secrets SECRETS = new Secrets(CLIENT, INTERNAL);

    final TreeMap<Integer, Broker> brokers = new TreeMap<>();
    Controller controller;
    private final Path dir;
    private final int controllerPort;
    private final TreeMap<Integer, Integer> ports = new TreeMap<>();
    private final boolean flush;

    TestCluster(Path dir, int size) throws IOException { this(dir, size, false); }

    TestCluster(Path dir, int size, boolean flush) throws IOException {
        this.dir = dir;
        this.flush = flush;
        this.controllerPort = freePort();
        startController();
        for (int i = 1; i <= size; i++) {
            ports.put(i, freePort());
            start(i);
        }
        until("all brokers registered", () -> brokers.values().stream().allMatch(b -> b.view().nodes().size() == size));
    }

    private static int freePort() throws IOException {
        try (var s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    void startController() throws IOException {
        controller = new Controller(new Controller.Settings(controllerPort, dir.resolve("controller"), 800, 100, 0, 2, Math.min(3, 3)), SECRETS, Clock.systemUTC());
    }

    void start(int id) throws IOException {
        brokers.put(id, new Broker(new Broker.Settings(id, ports.get(id), dir.resolve("broker-" + id), "localhost", controllerPort, "localhost", "localhost", 0, "z" + id,
                flush, true, 600, 1000, 200, 1 << 20), SECRETS, Clock.systemUTC(), e -> { throw e; }));
    }

    /** Both die, and each comes back where the other one was, as containers do that start at the same time. */
    void exchange(int x, int y) throws IOException {
        kill(x);
        kill(y);
        int port = ports.get(x);
        ports.put(x, ports.get(y));
        ports.put(y, port);
        start(y);                       // at the address where the others still look for x
        try {
            Thread.sleep(300);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        start(x);
    }

    void kill(int id) { brokers.remove(id).kill(); }

    String addresses() { return String.join(",", ports.values().stream().map(p -> "localhost:" + p).toList()); }

    void topic(String name, int partitions, int rf, int minInSync) { topic(name, partitions, rf, minInSync, LogConfig.DEFAULT); }

    void topic(String name, int partitions, int rf, int minInSync, LogConfig config) {
        try (var c = new ClusterClient(addresses(), CLIENT)) {
            c.createTopic(new TopicRequest(name, partitions, rf, minInSync, config));
        }
        until("topic " + name + " everywhere", () -> brokers.values().stream().allMatch(b -> b.view().topics().containsKey(name)));
    }

    ClusterView.PartitionState state(String topic, int partition) { return controller.view().partition(topic, partition).orElseThrow(); }

    int leader(String topic, int partition) { return state(topic, partition).leader(); }

    static void until(String what, BooleanSupplier condition) {
        long end = System.nanoTime() + 20_000_000_000L;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > end) throw new AssertionError("still not true after 20 s: " + what);
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
    }

    @Override
    public void close() {
        brokers.values().forEach(Broker::kill);
        controller.close();
    }
}
