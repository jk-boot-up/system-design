package com.jkbootup.queue.cli;

import com.jkbootup.queue.admin.HttpAdmin;
import com.jkbootup.queue.broker.Broker;
import com.jkbootup.queue.client.ClusterClient;
import com.jkbootup.queue.client.Consumer;
import com.jkbootup.queue.client.Producer;
import com.jkbootup.queue.cluster.Controller;
import com.jkbootup.queue.cluster.TopicRequest;
import com.jkbootup.queue.log.LogConfig;
import com.jkbootup.queue.net.QueueException;
import com.jkbootup.queue.net.Secrets;
import com.jkbootup.queue.record.TopicPartition;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.Security;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;

/** One program for everything: a node of the cluster, or a tool that talks to one. */
public final class Main {
    private static final String USAGE = """
            queue node                                         run a broker or a controller (QUEUE_ROLE)
            queue create TOPIC [--partitions 3] [--replicas 3] [--min-in-sync 2] [--segment-bytes N] [--retention-ms N] [--retention-bytes N] [--compact]
            queue topics                                       every partition with leader, epoch and in-sync set
            queue produce TOPIC [--key K] [--acks -1|0|1] [--count N] [MESSAGE]     without a message: one per input line, "key<TAB>value" or "value"
            queue consume TOPIC [--group G] [--max N] [--seconds N] [--latest] [--work-ms N] [--quiet]
            queue group GROUP                                  members, positions and lag
            queue perf TOPIC [--rate N] [--seconds N] [--size N] [--acks N] [--batch N] [--linger N] [--compress] [--no-consumer]
            queue trial TOPIC [--seconds N] [--acks N] [--rate N] [--no-idempotence]     send, break something meanwhile, then count what was lost
            Tools read QUEUE_BROKERS and QUEUE_CLIENT_SECRET.""";

    private Main() {}

    public static void main(String[] argv) throws Exception {
        // Java keeps the address of a name for 30 seconds. A broker that comes back elsewhere would stay away that long.
        Security.setProperty("networkaddress.cache.ttl", "3");
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        var a = new Args(argv);
        String command = a.words.isEmpty() ? "help" : a.words.getFirst();
        if (command.equals("node")) {
            node(System.getenv());
            return;
        }
        String brokers = System.getenv().getOrDefault("QUEUE_BROKERS", "localhost:20501,localhost:20502,localhost:20503"), secret = System.getenv("QUEUE_CLIENT_SECRET");
        try {
            if (!command.equals("help") && secret == null) throw new IllegalArgumentException("QUEUE_CLIENT_SECRET is not set");
            switch (command) {
                case "create" -> create(brokers, secret, a);
                case "topics" -> topics(brokers, secret);
                case "produce" -> produce(brokers, secret, a);
                case "consume" -> consume(brokers, secret, a);
                case "group" -> group(brokers, secret, a);
                case "perf" -> Perf.run(brokers, secret, a);
                case "trial" -> {
                    var options = Producer.Options.DEFAULT.withAcks(a.number("acks", -1)).withIdempotence(!a.flag("no-idempotence"));
                    System.out.println(Trial.run(brokers, secret, a.word(1, "topic"), a.big("seconds", 15) * 1000, 50, a.number("rate", 2000), options));
                }
                default -> System.out.println(USAGE);
            }
        } catch (IllegalArgumentException | QueueException e) {
            System.err.println("queue: " + e.getMessage());
            System.exit(1);
        } catch (IOException e) {
            System.err.println("queue: no broker can be reached: " + e.getMessage());
            System.exit(1);
        }
        System.exit(0);
    }

    // ---------- node ----------

    private static void node(Map<String, String> env) throws Exception {
        var secrets = new Secrets(env.get("QUEUE_CLIENT_SECRET"), env.get("QUEUE_CLUSTER_SECRET"));
        int port = number(env, "QUEUE_PORT", 9092), httpPort = number(env, "QUEUE_HTTP_PORT", 8080);
        Path dir = Path.of(env.getOrDefault("QUEUE_DIR", "/data"));
        String token = env.get("QUEUE_ADMIN_TOKEN");
        // A node that has lost a thread to an unexpected error is neither dead nor alive. Dead is better: the others know what to do then.
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            System.err.println("fatal in " + t.getName() + ": " + e);
            Runtime.getRuntime().halt(70);
        });
        var stop = new CountDownLatch(1);
        AutoCloseable node, http;
        if (env.getOrDefault("QUEUE_ROLE", "broker").equals("controller")) {
            var c = new Controller(new Controller.Settings(port, dir, number(env, "QUEUE_BROKER_SESSION_MS", 3000), number(env, "QUEUE_HEARTBEAT_MS", 500),
                    number(env, "QUEUE_PREFER_FIRST_AFTER_MS", 10_000), number(env, "QUEUE_OFFSETS_PARTITIONS", 4), number(env, "QUEUE_OFFSETS_REPLICATION", 3)), secrets, Clock.systemUTC());
            http = HttpAdmin.forController(httpPort, token, c::view);
            node = c;
        } else {
            int id = env.containsKey("QUEUE_ID") ? number(env, "QUEUE_ID", 0) : idFromHostName(env.getOrDefault("HOSTNAME", ""));
            String host = env.getOrDefault("QUEUE_HOST", "localhost");
            var b = new Broker(new Broker.Settings(id, port, dir, env.getOrDefault("QUEUE_CONTROLLER_HOST", "controller"), number(env, "QUEUE_CONTROLLER_PORT", 9092), host,
                    env.getOrDefault("QUEUE_EXTERNAL_HOST", host), number(env, "QUEUE_EXTERNAL_PORT", port), env.getOrDefault("QUEUE_ZONE", "zone-1"),
                    env.getOrDefault("QUEUE_FLUSH", "replicas").equals("always"), !env.getOrDefault("QUEUE_ZERO_COPY", "true").equals("false"),
                    number(env, "QUEUE_MAX_LAG_MS", 2000), number(env, "QUEUE_GROUP_SESSION_MS", 6000), number(env, "QUEUE_CLEAN_EVERY_MS", 5000),
                    number(env, "QUEUE_MAX_BATCH_BYTES", 1 << 20)), secrets, Clock.systemUTC(), e -> Runtime.getRuntime().halt(74));
            http = HttpAdmin.forBroker(httpPort, token, b);
            node = b;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                http.close();
                node.close();
            } catch (Exception e) {
                System.err.println("closing: " + e);
            }
            stop.countDown();
        }));
        stop.await();
    }

    private static int number(Map<String, String> env, String name, int otherwise) { return env.containsKey(name) ? Integer.parseInt(env.get(name)) : otherwise; }

    /** broker-2 → 2: the pods of a stateful set have no other way to learn their number. */
    private static int idFromHostName(String name) {
        int dash = name.lastIndexOf('-');
        if (dash < 0 || !name.substring(dash + 1).matches("\\d{1,4}")) throw new IllegalArgumentException("QUEUE_ID is not set and the host name '" + name + "' does not end in a number");
        return Integer.parseInt(name.substring(dash + 1));
    }

    // ---------- tools ----------

    private static void create(String brokers, String secret, Args a) {
        var d = LogConfig.DEFAULT;
        int replicas = a.number("replicas", 3);
        var config = new LogConfig(a.number("segment-bytes", d.segmentBytes()), d.segmentMs(), a.big("retention-ms", d.retentionMs()), a.big("retention-bytes", d.retentionBytes()), d.indexInterval(), a.flag("compact"));
        try (var c = new ClusterClient(brokers, secret)) {
            c.createTopic(new TopicRequest(a.word(1, "topic"), a.number("partitions", 3), replicas, a.number("min-in-sync", Math.max(1, replicas - 1)), config).checked());
            System.out.println("created " + a.word(1, "topic"));
        }
    }

    private static void topics(String brokers, String secret) throws IOException {
        try (var c = new ClusterClient(brokers, secret)) {
            var view = c.refresh();
            for (var n : view.nodes()) System.out.printf("broker %d  %-22s %s  %s%n", n.id(), n.externalHost() + ":" + n.externalPort(), n.zone(), n.alive() ? "alive" : "GONE");
            for (var t : view.topics().values()) for (var p : t.partitions())
                System.out.printf("%-24s leader %-4s epoch %-3d replicas %-10s in sync %s%n", t.name() + "-" + p.index(), p.leader() < 0 ? "NONE" : p.leader(), p.leaderEpoch(), p.replicas(), p.inSync());
        }
    }

    private static void produce(String brokers, String secret, Args a) throws IOException {
        String topic = a.word(1, "topic"), key = a.text("key", null);
        try (var p = new Producer(brokers, secret, Producer.Options.DEFAULT.withAcks(a.number("acks", -1)).withDeliveryTimeout(a.big("timeout-ms", 30_000)))) {
            var sent = new ArrayList<CompletableFuture<Producer.Sent>>();
            if (a.words.size() > 2) for (int i = 0; i < a.number("count", 1); i++) sent.add(p.send(topic, bytes(key), bytes(a.words.get(2) + (a.number("count", 1) > 1 ? " " + i : ""))));
            else try (var in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                for (String line = in.readLine(); line != null; line = in.readLine()) {
                    int tab = line.indexOf('\t');
                    sent.add(tab < 0 ? p.send(topic, bytes(key), bytes(line)) : p.send(topic, bytes(line.substring(0, tab)), bytes(line.substring(tab + 1))));
                }
            }
            p.flush();
            Producer.Sent last = null;
            for (var s : sent) {
                try {
                    last = s.join();
                } catch (java.util.concurrent.CompletionException e) {
                    if (e.getCause() instanceof QueueException q) throw q;
                    throw e;
                }
            }
            System.out.println("sent " + sent.size() + (last == null ? "" : ", last at " + last.partition() + "@" + last.offset()));
        }
    }

    private static byte[] bytes(String s) { return s == null ? null : s.getBytes(StandardCharsets.UTF_8); }

    private static void consume(String brokers, String secret, Args a) throws InterruptedException {
        String topic = a.word(1, "topic"), group = a.text("group", "cli-" + System.nanoTime());
        long max = a.big("max", Long.MAX_VALUE), until = System.nanoTime() + a.big("seconds", 10) * 1_000_000_000L, count = 0, work = a.big("work-ms", 0);
        boolean quiet = a.flag("quiet");
        var talk = new Consumer.Rebalance() {
            @Override public void assigned(java.util.Collection<TopicPartition> p) { System.err.println("+ reads " + p); }
            @Override public void revoked(java.util.Collection<TopicPartition> p) { System.err.println("- gives back " + p); }
            @Override public void lost(java.util.Collection<TopicPartition> p) { System.err.println("! lost " + p); }
        };
        try (var c = new Consumer(brokers, secret, Consumer.Options.group(group).from(a.flag("latest") ? Consumer.Start.LATEST : Consumer.Start.EARLIEST), talk)) {
            c.subscribe(topic);
            while (count < max && System.nanoTime() < until) {
                var got = c.poll(300);
                var notShown = new java.util.HashMap<TopicPartition, Long>();
                for (var m : got) {
                    if (count >= max) {
                        notShown.putIfAbsent(m.partition(), m.message().offset());
                        continue;
                    }
                    count++;
                    if (work > 0) Thread.sleep(work);
                    if (!quiet) System.out.printf("%s@%d  %s  %s = %s%n", m.partition(), m.message().offset(), Instant.ofEpochMilli(m.message().timestamp()), m.message().keyText(), m.message().valueText());
                }
                notShown.forEach(c::seek);      // otherwise the group would never see them
                if (!got.isEmpty()) c.commit();
            }
        }
        System.out.println("read " + count);
    }

    private static void group(String brokers, String secret, Args a) {
        try (var c = new ClusterClient(brokers, secret)) {
            var s = c.describeGroup(a.word(1, "group"));
            System.out.printf("generation %d.%d, %d members, %s%n", s.generation() >>> 32, s.generation() & 0xFFFFFFFFL, s.members().size(), s.settled() ? "settled" : "partitions are moving");
            s.members().forEach((m, p) -> System.out.println("  " + m + " reads " + p));
            long total = 0;
            for (var e : s.positions().entrySet()) {
                long lag = c.offset(e.getKey(), Broker.LATEST) - e.getValue();
                total += lag;
                System.out.printf("  %-24s position %-8d lag %d%n", e.getKey(), e.getValue(), lag);
            }
            System.out.println("total lag " + total);
        }
    }
}
