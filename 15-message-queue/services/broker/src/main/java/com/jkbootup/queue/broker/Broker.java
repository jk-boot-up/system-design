package com.jkbootup.queue.broker;

import com.jkbootup.queue.admin.Metrics;
import com.jkbootup.queue.cluster.ClusterView;
import com.jkbootup.queue.cluster.Controller;
import com.jkbootup.queue.cluster.ClusterView.Node;
import com.jkbootup.queue.cluster.ClusterView.PartitionState;
import com.jkbootup.queue.cluster.ClusterView.Topic;
import com.jkbootup.queue.cluster.TopicRequest;
import com.jkbootup.queue.group.GroupCoordinator;
import com.jkbootup.queue.log.LogSlice;
import com.jkbootup.queue.log.PartitionLog;
import com.jkbootup.queue.log.StorageException;
import com.jkbootup.queue.net.Api;
import com.jkbootup.queue.net.Connection;
import com.jkbootup.queue.net.ErrorCode;
import com.jkbootup.queue.net.In;
import com.jkbootup.queue.net.Out;
import com.jkbootup.queue.net.QueueException;
import com.jkbootup.queue.net.Reply;
import com.jkbootup.queue.net.Secrets;
import com.jkbootup.queue.net.Server;
import com.jkbootup.queue.record.Batch;
import com.jkbootup.queue.record.TopicPartition;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** A broker: holds replicas, serves producers and consumers for the partitions it leads, and follows the other brokers for the rest. */
public final class Broker implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(Broker.class);
    private static final int CALL_TIMEOUT_MS = 5_000, MAX_WAIT_MS = 10_000, MAX_FETCH = 32 << 20;
    private static final long MAX_CLOCK_AHEAD_MS = 3_600_000;

    /**
     * @param host            where the other brokers reach this one
     * @param externalHost    where clients reach it; often another address, for example from outside a container network
     * @param flushEveryAppend force every append to disk before it counts; otherwise the copies on other machines protect it
     * @param maxLagMs        a follower that is behind for longer leaves the in-sync set
     */
    public record Settings(int id, int port, Path dir, String controllerHost, int controllerPort, String host, String externalHost, int externalPort, String zone,
                           boolean flushEveryAppend, boolean zeroCopy, long maxLagMs, long groupSessionMs, long cleanEveryMs, int maxBatchBytes) {}

    private final Settings settings;
    private final Secrets secrets;
    private final Clock clock;
    private final Consumer<StorageException> onFatal;
    private final long incarnation = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    private final Map<TopicPartition, Replica> replicas = new ConcurrentHashMap<>();
    private final Map<Integer, ReplicaFetcher> fetchers = new ConcurrentHashMap<>();
    private final Map<TopicPartition, Long> savedHighWatermarks;
    private final FileChannel directoryLock;
    private final GroupCoordinator coordinator;
    private final Server server;
    private final Metrics metrics = new Metrics();
    private final Object viewLock = new Object();
    private volatile ClusterView view = ClusterView.EMPTY;
    private volatile long controllerHeardAt;
    private volatile Connection heartbeats, requests;
    private volatile boolean closed;

    public Broker(Settings settings, Secrets secrets, Clock clock, Consumer<StorageException> onFatal) throws IOException {
        this.settings = settings;
        this.secrets = secrets;
        this.clock = clock;
        this.onFatal = onFatal;
        Files.createDirectories(settings.dir());
        this.directoryLock = FileChannel.open(settings.dir().resolve("lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        if (directoryLock.tryLock() == null) throw new IOException(settings.dir() + " is used by another broker");
        this.savedHighWatermarks = loadHighWatermarks();
        this.coordinator = new GroupCoordinator(new OffsetStorage(), clock, settings.groupSessionMs());
        this.server = new Server(settings.id(), settings.port(), secrets, settings.maxBatchBytes() + 4096, 64 << 20, settings.zeroCopy(), this::handle);
        Thread.ofPlatform().name("heartbeat-" + settings.id()).start(this::heartbeat);
        Thread.ofPlatform().name("housekeeping-" + settings.id()).start(this::housekeeping);
        log.info("broker {} on port {}", settings.id(), server.port());
    }

    public int id() { return settings.id(); }
    public int port() { return server.port(); }
    public ClusterView view() { return view; }
    public Metrics metrics() { return metrics; }
    public GroupCoordinator groups() { return coordinator; }

    /** Ready to serve: it has a view of the cluster and has talked to the controller at least once. */
    public boolean ready() { return !closed && view.version() > 0; }

    // ---------- the controller ----------

    private Node self() {
        int port = server.port();
        return new Node(settings.id(), incarnation, settings.host(), port, settings.externalHost(), settings.externalPort() == 0 ? port : settings.externalPort(), settings.zone(), true);
    }

    private Out heartbeatBody(boolean leaving) {
        Node n = self();
        return new Out().i32(n.id()).i64(n.incarnation()).str(n.host()).i32(n.port()).str(n.externalHost()).i32(n.externalPort()).str(n.zone()).i64(view.version()).bool(leaving);
    }

    private Connection toController() throws IOException {
        return Connection.open(settings.controllerHost(), settings.controllerPort(), Controller.CONTROLLER, Secrets.Role.CLUSTER, secrets.cluster(), CALL_TIMEOUT_MS);
    }

    private void heartbeat() {
        while (!closed) {
            try {
                if (heartbeats == null || heartbeats.isClosed()) heartbeats = toController();
                In in = heartbeats.call(Api.BROKER_HEARTBEAT, heartbeatBody(false), CALL_TIMEOUT_MS);
                controllerHeardAt = clock.millis();
                if (in.bool()) apply(ClusterView.read(in));
            } catch (IOException | QueueException e) {
                if (closed) return;
                log.debug("no answer from the controller: {}", e.toString());
                sleep(200);
            } catch (StorageException e) {
                fatal(e);
                return;
            } catch (RuntimeException e) {
                log.error("heartbeat failed", e);
                sleep(200);
            }
        }
    }

    private void apply(ClusterView now) {
        synchronized (viewLock) {
            if (closed) return;
            if (now.version() < view.version()) {
                log.error("the controller offers view {} but this broker has seen {}: did it lose its disk? Keeping the newer one", now.version(), view.version());
                sleep(1000);
                return;
            }
            for (Topic t : now.topics().values()) for (PartitionState p : t.partitions()) {
                if (!p.replicas().contains(settings.id())) continue;
                var id = new TopicPartition(t.name(), p.index());
                Replica r = replicas.computeIfAbsent(id, x -> open(x, t));
                Replica.Role role = r.apply(p);
                if (role == Replica.Role.UNCHANGED) continue;
                log.info("{} is {} in epoch {}", id, role, p.leaderEpoch());
                if (t.name().equals(ClusterView.OFFSETS_TOPIC)) {
                    if (role == Replica.Role.LEADER) coordinator.lead(p.index(), p.leaderEpoch());
                    else coordinator.resign(p.index());
                }
            }
            view = now;                                     // last: whoever sees this broker as leader finds it ready
            for (Node n : now.nodes()) if (n.id() != settings.id()) fetchers.computeIfAbsent(n.id(), leader -> new ReplicaFetcher(settings.id(), incarnation, leader,
                    x -> view.node(x).orElseThrow(), () -> List.copyOf(replicas.values()),
                    to -> Connection.open(to.host(), to.port(), to.id(), Secrets.Role.CLUSTER, secrets.cluster(), CALL_TIMEOUT_MS), this::fatal));
            fetchers.values().forEach(ReplicaFetcher::wake);
            viewLock.notifyAll();
        }
    }

    private Replica open(TopicPartition id, Topic t) {
        PartitionLog data = PartitionLog.open(settings.dir().resolve(id.toString()), t.config(), clock);
        var r = data.recovery();
        if (data.end() > 0) log.info("{} holds {} to {}; scanned {} segments, trusted {}, cut {} bytes", id, data.start(), data.end(), r.segmentsScanned(), r.segmentsTrusted(), r.bytesCut());
        return new Replica(id, data, t.minInSync(), savedHighWatermarks.getOrDefault(id, 0L),
                new Replica.Settings(settings.id(), settings.flushEveryAppend(), settings.maxLagMs()), clock, this::askForInSync);
    }

    private Connection requests() throws IOException {
        synchronized (secrets) {
            if (requests == null || requests.isClosed()) requests = toController();
            return requests;
        }
    }

    /** Repeats until the controller answers: as long as the outcome is unknown the leader has to wait for the members of both sets. */
    private void askForInSync(Replica replica, PartitionState seen, List<Integer> wanted, Map<Integer, Long> incarnations) {
        Thread.startVirtualThread(() -> {
            while (!closed && replica.state().version() == seen.version()) {
                try {
                    var out = new Out().str(replica.id.topic()).i32(replica.id.partition()).i32(settings.id()).i32(seen.leaderEpoch()).i32(seen.version()).list(wanted, Out::i32);
                    for (int id : wanted) out.i64(incarnations.get(id));
                    PartitionState now = ClusterView.readPartition(requests().call(Api.ALTER_ISR, out, CALL_TIMEOUT_MS));
                    replica.inSyncAnswered(seen, now);
                    if (now.version() == seen.version()) return;
                } catch (IOException | QueueException e) {
                    log.debug("in-sync change of {} not answered: {}", replica.id, e.toString());
                    sleep(200);
                }
            }
        });
    }

    // ---------- requests ----------

    private CompletableFuture<Reply> handle(Api api, In in, Secrets.Role role) {
        metrics.counter("queue_requests_total{api=\"" + api + "\"}").increment();
        try {
            return switch (api) {
                case METADATA -> done(metadata());
                case CREATE_TOPIC -> {
                    createTopic(ClusterView.readSettings(in));
                    yield done(Reply.of(new Out()));
                }
                case PRODUCE -> produce(in, role);
                case FETCH -> done(fetch(in, false));
                case REPLICA_FETCH -> done(fetch(in, true));
                case LIST_OFFSETS -> done(listOffsets(in));
                case GROUP_HEARTBEAT -> done(groupHeartbeat(in));
                case LEAVE_GROUP -> {
                    coordinator.leave(in.str(), in.str());
                    yield done(Reply.of(new Out()));
                }
                case COMMIT_OFFSETS -> commitOffsets(in);
                case FETCH_OFFSETS -> done(fetchOffsets(in));
                case DESCRIBE_GROUP -> done(describeGroup(in));
                default -> done(Reply.error(ErrorCode.INVALID_REQUEST, "a broker does not answer " + api));
            };
        } catch (StorageException e) {
            fatal(e);
            throw e;
        } catch (IllegalArgumentException e) {
            return done(Reply.error(ErrorCode.INVALID_REQUEST, e.getMessage()));
        }
    }

    private static CompletableFuture<Reply> done(Reply r) { return CompletableFuture.completedFuture(r); }

    private Reply metadata() {
        var out = new Out(1024);
        view.write(out);
        return Reply.of(out);
    }

    /** Passes the wish on to the controller and returns when this broker knows the topic. */
    public void createTopic(TopicRequest request) {
        var wish = request.checked();
        var out = new Out();
        ClusterView.writeSettings(out, wish.name(), wish.partitions(), wish.replicationFactor(), wish.minInSync(), wish.config());
        try {
            requests().call(Api.CONTROLLER_CREATE_TOPIC, out, CALL_TIMEOUT_MS);
        } catch (IOException e) {
            throw new QueueException(ErrorCode.CONTROLLER_UNAVAILABLE, e.getMessage());
        }
        synchronized (viewLock) {                           // so that the client's next question to this broker finds the topic
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!view.topics().containsKey(wish.name()) && System.nanoTime() < until && !closed) {
                try {
                    viewLock.wait(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    private Replica replica(String topic, int partition) {
        Replica r = replicas.get(new TopicPartition(topic, partition));
        if (r == null) throw new QueueException(view.partition(topic, partition).isPresent() ? ErrorCode.NOT_LEADER : ErrorCode.UNKNOWN_PARTITION, topic + "-" + partition + " is not on this broker");
        return r;
    }

    private CompletableFuture<Reply> produce(In in, Secrets.Role role) {
        long started = System.nanoTime();
        int acks = in.i8(), timeoutMs = Math.clamp(in.i32(), 1, 60_000);
        String topic = in.str();
        int partition = in.i32();
        ByteBuffer batch = in.bytes();
        if (acks < -1 || acks > 1) throw new QueueException(ErrorCode.INVALID_REQUEST, "acks must be -1, 0 or 1");
        if (topic == null || topic.startsWith("__")) throw new QueueException(ErrorCode.NOT_AUTHORIZED, "internal topics cannot be written");
        if (batch.remaining() > settings.maxBatchBytes()) throw new QueueException(ErrorCode.BATCH_TOO_LARGE, batch.remaining() + " bytes, at most " + settings.maxBatchBytes());
        if (batch.remaining() < Batch.HEADER) throw new QueueException(ErrorCode.CORRUPT_BATCH, "no batch");
        // A message from the far future would keep its segment from ever being deleted by age.
        if (Batch.maxTimestampAt(batch, 0) > clock.millis() + MAX_CLOCK_AHEAD_MS) throw new QueueException(ErrorCode.INVALID_REQUEST, "the timestamp is more than an hour ahead");
        int bytes = batch.remaining(), messages = batch.getInt(55);
        Replica r = replica(topic, partition);
        return withTimeout(r.produce(batch, acks), timeoutMs).thenApply(p -> {
            metrics.counter("queue_produced_batches_total").increment();
            if (p.duplicate()) metrics.counter("queue_duplicate_batches_total").increment();
            else {
                metrics.counter("queue_produced_messages_total").add(messages);
                metrics.counter("queue_produced_bytes_total").add(bytes);
            }
            metrics.histogram("queue_produce_seconds").record(System.nanoTime() - started);
            return Reply.of(new Out().i64(p.baseOffset()).bool(p.duplicate()));
        });
    }

    private static <T> CompletableFuture<T> withTimeout(CompletableFuture<T> f, int timeoutMs) {
        if (f.isDone()) return f;
        return f.orTimeout(timeoutMs, TimeUnit.MILLISECONDS).exceptionallyCompose(t -> CompletableFuture.failedFuture(
                t instanceof TimeoutException ? new QueueException(ErrorCode.REQUEST_TIMED_OUT, "the in-sync replicas did not confirm in " + timeoutMs + " ms") : t));
    }

    private record Wanted(String topic, int partition, int epoch, long offset, int lastEpoch, int maxBytes) {}

    private record Part(ErrorCode error, Replica.Fetched data) {}

    /**
     * Fetches of consumers and of followers. When there is too little to send, the request waits here until a partition has news: a reader at the end
     * of the log learns about a message at once and still asks only a few times per second.
     */
    private Reply fetch(In in, boolean replicaFetch) {
        int who = replicaFetch ? in.i32() : -1;
        long whoseIncarnation = replicaFetch ? in.i64() : 0;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.clamp(in.i32(), 0, MAX_WAIT_MS));
        int minBytes = in.i32(), maxBytes = Math.clamp(in.i32(), 1, MAX_FETCH);
        List<Wanted> wanted = in.list(i -> replicaFetch ? new Wanted(i.str(), i.i32(), i.i32(), i.i64(), i.i32(), i.i32()) : new Wanted(i.str(), i.i32(), -1, i.i64(), -1, i.i32()));
        var signal = new Signal();
        var listeningTo = new ArrayList<Replica>();
        for (Wanted w : wanted) {
            Replica r = replicas.get(new TopicPartition(w.topic, w.partition));
            if (r != null) {
                r.listen(signal);
                listeningTo.add(r);
            }
        }
        try {
            while (true) {
                var parts = new ArrayList<Part>();
                boolean answer = false, complete = false;
                try {
                    int bytes = 0;
                    for (Wanted w : wanted) {
                        Part p = fetchOne(w, who, whoseIncarnation, Math.min(w.maxBytes, maxBytes - bytes), replicaFetch, bytes >= maxBytes);
                        parts.add(p);
                        if (p.error != ErrorCode.NONE || p.data.diverged() != null) answer = true;
                        if (p.data != null) bytes += p.data.slice().length();
                    }
                    if (answer || bytes >= minBytes || System.nanoTime() >= deadline || closed) {
                        complete = true;
                        metrics.counter(replicaFetch ? "queue_replicated_bytes_total" : "queue_fetched_bytes_total").add(bytes);
                        return encode(parts);
                    }
                } finally {
                    if (!complete) for (Part p : parts) if (p.data != null) p.data.slice().close();
                }
                signal.await(deadline);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new QueueException(ErrorCode.INTERNAL, "interrupted");
        } finally {
            for (Replica r : listeningTo) r.unlisten(signal);
        }
    }

    private Part fetchOne(Wanted w, int who, long whoseIncarnation, int maxBytes, boolean replicaFetch, boolean full) {
        try {
            if (!replicaFetch && w.topic != null && w.topic.startsWith("__")) throw new QueueException(ErrorCode.NOT_AUTHORIZED, "internal topics cannot be read");
            Replica r = replica(w.topic, w.partition);
            if (full) return new Part(ErrorCode.NONE, new Replica.Fetched(LogSlice.EMPTY, r.highWatermark(), r.data.start(), null));
            return new Part(ErrorCode.NONE, replicaFetch ? r.readAsReplica(who, whoseIncarnation, w.epoch, w.offset, w.lastEpoch, maxBytes) : r.readCommitted(w.offset, maxBytes));
        } catch (QueueException e) {
            Replica r = replicas.get(new TopicPartition(w.topic, w.partition));
            return new Part(e.code, r == null ? null : new Replica.Fetched(LogSlice.EMPTY, r.highWatermark(), r.data.start(), null));
        }
    }

    private static Reply encode(List<Part> parts) {
        var out = new ArrayList<Object>();
        for (int i = 0; i < parts.size(); i++) {
            Part p = parts.get(i);
            var head = new Out(48);
            if (i == 0) head.i32(parts.size());
            Replica.Fetched d = p.data;
            head.i16(p.error.ordinal()).i64(d == null ? -1 : d.highWatermark()).i64(d == null ? -1 : d.logStart());
            boolean cut = d != null && d.diverged() != null;
            head.i32(cut ? d.diverged().epoch() : -1).i64(cut ? d.diverged().endOffset() : -1).bool(cut);
            head.i32(d == null ? 0 : d.slice().length());
            out.add(head.done());
            if (d != null && d.slice().length() > 0) out.add(d.slice());
        }
        if (parts.isEmpty()) out.add(new Out().i32(0).done());
        return new Reply(ErrorCode.NONE, out);
    }

    public static final long LATEST = -1, EARLIEST = -2;

    private Reply listOffsets(In in) {
        Replica r = replica(in.str(), in.i32());
        long time = in.i64();
        if (!r.isLeader()) throw new QueueException(ErrorCode.NOT_LEADER, r.id.toString());
        long offset = time == LATEST ? r.highWatermark() : time == EARLIEST ? r.data.start() : Math.min(r.data.offsetForTime(time), r.highWatermark());
        return Reply.of(new Out().i64(offset));
    }

    // ---------- groups ----------

    static TopicPartition readPartition(In in) { return new TopicPartition(in.str(), in.i32()); }

    private Reply groupHeartbeat(In in) {
        String group = in.str(), member = in.str();
        boolean joining = in.bool();
        var topics = Set.copyOf(in.list(In::str));
        var holding = Set.copyOf(in.list(Broker::readPartition));
        if (member == null || member.length() > 100) throw new QueueException(ErrorCode.INVALID_REQUEST, "a member needs an id");
        var grant = coordinator.heartbeat(group, member, joining, topics, holding);
        return Reply.of(new Out().i64(grant.generation()).i64(settings.groupSessionMs()).list(grant.assigned(), (o, p) -> o.str(p.topic()).i32(p.partition())));
    }

    private CompletableFuture<Reply> commitOffsets(In in) {
        String group = in.str(), member = in.str();
        var positions = new HashMap<TopicPartition, Long>();
        in.list(i -> positions.put(readPartition(i), i.i64()));
        return withTimeout(coordinator.commit(group, member, positions), CALL_TIMEOUT_MS - 1000).thenApply(x -> Reply.of(new Out()));
    }

    private Reply fetchOffsets(In in) {
        var found = coordinator.positions(in.str(), in.list(Broker::readPartition));
        return Reply.of(new Out().list(List.copyOf(found.entrySet()), (o, e) -> o.str(e.getKey().topic()).i32(e.getKey().partition()).i64(e.getValue())));
    }

    private Reply describeGroup(In in) {
        var s = coordinator.describe(in.str());
        var out = new Out().i64(s.members().generation()).bool(s.members().settled());
        out.list(List.copyOf(s.members().members().entrySet()), (o, e) -> o.str(e.getKey()).list(e.getValue(), (o2, p) -> o2.str(p.topic()).i32(p.partition())));
        out.list(List.copyOf(s.positions().entrySet()), (o, e) -> o.str(e.getKey().topic()).i32(e.getKey().partition()).i64(e.getValue()));
        return Reply.of(out);
    }

    private final class OffsetStorage implements GroupCoordinator.Storage {
        @Override
        public CompletableFuture<Long> append(int partition, ByteBuffer batch) {
            return replica(ClusterView.OFFSETS_TOPIC, partition).produce(batch, -1).thenApply(Replica.Produced::baseOffset);
        }

        @Override
        public void read(int partition, Consumer<Batch> each) { replica(ClusterView.OFFSETS_TOPIC, partition).data.forEach(each); }

        @Override
        public Collection<TopicPartition> partitionsOf(Set<String> topics) {
            var out = new ArrayList<TopicPartition>();
            for (String name : topics) {
                Topic t = view.topics().get(name);
                if (t != null) for (PartitionState p : t.partitions()) out.add(new TopicPartition(name, p.index()));
            }
            return out;
        }

        @Override
        public int offsetsPartitions() {
            Topic t = view.topics().get(ClusterView.OFFSETS_TOPIC);
            return t == null ? 0 : t.partitions().size();
        }
    }

    // ---------- housekeeping ----------

    private void housekeeping() {
        long cleanedAt = clock.millis(), savedAt = cleanedAt;
        while (!closed) {
            sleep(Math.clamp(settings.maxLagMs() / 4, 20, 500));
            try {
                replicas.values().forEach(Replica::dropSlowFollowers);
                long now = clock.millis();
                if (now - savedAt >= 1000) {
                    saveHighWatermarks();
                    savedAt = now;
                }
                if (now - cleanedAt >= settings.cleanEveryMs()) {
                    for (Replica r : replicas.values()) {
                        int gone = r.data.applyRetention(r.highWatermark());
                        if (gone > 0) log.info("{} deleted {} old segments and starts at {}", r.id, gone, r.data.start());
                        if (r.data.config().compact()) r.data.compact(r.highWatermark());
                    }
                    cleanedAt = clock.millis();
                }
            } catch (StorageException e) {
                if (!closed) fatal(e);
                return;
            } catch (IOException e) {
                if (!closed) fatal(new StorageException("saving the high watermarks", e));
                return;
            } catch (RuntimeException e) {
                if (!closed) log.error("housekeeping failed", e);
            }
        }
    }

    private synchronized void saveHighWatermarks() throws IOException {
        var text = new StringBuilder();
        replicas.forEach((id, r) -> text.append(id.topic()).append(' ').append(id.partition()).append(' ').append(r.highWatermark()).append('\n'));
        Path file = settings.dir().resolve("high-watermarks"), tmp = settings.dir().resolve("high-watermarks.tmp");
        Files.writeString(tmp, text);                       // not forced: an old value is safe, the leader corrects it within one fetch
        Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    private Map<TopicPartition, Long> loadHighWatermarks() throws IOException {
        Path file = settings.dir().resolve("high-watermarks");
        if (!Files.exists(file)) return Map.of();
        return Files.readAllLines(file).stream().map(l -> l.split(" ")).filter(p -> p.length == 3)
                .collect(Collectors.toMap(p -> new TopicPartition(p[0], Integer.parseInt(p[1])), p -> Long.parseLong(p[2])));
    }

    private void fatal(StorageException e) {
        if (closed) return;
        log.error("the disk failed; this broker stops so that another one can take over", e);
        onFatal.accept(e);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------- what the admin side shows ----------

    public record PartitionInfo(String topic, int partition, String role, int leader, int leaderEpoch, List<Integer> replicas, List<Integer> inSync,
                                long logStart, long highWatermark, long logEnd, long bytes, int segments) {}

    public List<PartitionInfo> partitions() {
        return replicas.values().stream().filter(r -> r.state() != null).sorted(java.util.Comparator.comparing(r -> r.id)).map(r -> {
            PartitionState s = r.state();
            return new PartitionInfo(r.id.topic(), r.id.partition(), r.isLeader() ? "leader" : r.isFollower() ? "follower" : "offline", s.leader(), s.leaderEpoch(), s.replicas(), s.inSync(),
                    r.data.start(), r.highWatermark(), r.data.end(), r.data.sizeInBytes(), r.data.segmentCount());
        }).toList();
    }

    public List<PartitionLog.SegmentInfo> segments(String topic, int partition) { return replica(topic, partition).data.describe(); }

    public String metricsText() {
        var out = new StringBuilder();
        metrics.write(out);
        var mine = partitions();
        out.append("# TYPE queue_partitions_led gauge\n");
        Metrics.line(out, "queue_partitions_led", mine.stream().filter(p -> p.role().equals("leader")).count());
        out.append("# TYPE queue_under_replicated_partitions gauge\n");
        Metrics.line(out, "queue_under_replicated_partitions", mine.stream().filter(p -> p.role().equals("leader") && p.inSync().size() < p.replicas().size()).count());
        out.append("# TYPE queue_offline_partitions gauge\n");
        Metrics.line(out, "queue_offline_partitions", mine.stream().filter(p -> p.leader() < 0).count());
        out.append("# TYPE queue_connections gauge\n");
        Metrics.line(out, "queue_connections", server.connections());
        out.append("# TYPE queue_request_bytes_held gauge\n");
        Metrics.line(out, "queue_request_bytes_held", server.requestBytesHeld());
        out.append("# TYPE queue_controller_silence_seconds gauge\n");
        Metrics.line(out, "queue_controller_silence_seconds", controllerHeardAt == 0 ? -1 : (clock.millis() - controllerHeardAt) / 1000.0);
        for (String kind : List.of("log_end", "high_watermark", "log_bytes")) {
            out.append("# TYPE queue_").append(kind).append(" gauge\n");
            for (var p : mine) Metrics.line(out, "queue_" + kind + "{topic=\"" + p.topic() + "\",partition=\"" + p.partition() + "\",role=\"" + p.role() + "\"}",
                    kind.equals("log_end") ? p.logEnd() : kind.equals("high_watermark") ? p.highWatermark() : p.bytes());
        }
        return out.toString();
    }

    // ---------- end ----------

    private void stopNetwork() {
        closed = true;
        fetchers.values().forEach(ReplicaFetcher::stop);
        server.close();
        for (Connection c : new Connection[]{heartbeats, requests}) if (c != null) c.close();
        synchronized (viewLock) {
            viewLock.notifyAll();
        }
    }

    /** Shuts down in order: hands over the leadership, saves the high watermarks and flushes. */
    @Override
    public void close() {
        if (closed) return;
        closed = true;                                      // no more heartbeats, which would bring it back to life
        if (heartbeats != null) heartbeats.close();
        try (Connection c = toController()) {
            c.call(Api.BROKER_HEARTBEAT, heartbeatBody(true), 2000);
        } catch (IOException | QueueException e) {
            log.warn("could not say goodbye to the controller: {}", e.toString());
        }
        stopNetwork();
        try {
            saveHighWatermarks();
            replicas.values().forEach(r -> r.data.close());
            directoryLock.close();
        } catch (IOException e) {
            log.warn("closing: {}", e.toString());
        }
    }

    /** What a killed process leaves behind: no farewell, no flush, no saved high watermarks. For the failure tests. */
    public void kill() {
        stopNetwork();
        replicas.values().forEach(r -> r.data.abandon());
        try {
            directoryLock.close();
        } catch (IOException e) {
            log.warn("closing: {}", e.toString());
        }
    }
}
