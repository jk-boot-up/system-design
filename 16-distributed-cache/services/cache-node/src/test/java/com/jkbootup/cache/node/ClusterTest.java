package com.jkbootup.cache.node;

import static com.jkbootup.cache.client.NodeConnection.utf8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.cache.client.CacheClient;
import com.jkbootup.cache.client.CacheUnavailableException;
import com.jkbootup.cache.client.LoadingCache;
import com.jkbootup.cache.client.NodeConnection;
import com.jkbootup.cache.client.Protection;
import com.jkbootup.cache.node.Membership.Address;
import com.jkbootup.cache.resp.RespError;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Real nodes with real sockets, all in this process. */
@Timeout(120)
class ClusterTest {
    private static final String PASSWORD = "a-password-for-the-tests";
    private static final Duration LONG = Duration.ofMinutes(5);

    private final Map<String, CacheNode> nodes = new TreeMap<>();
    private final Map<String, Address> addresses = new TreeMap<>();
    private CacheClient client;

    @BeforeEach
    void startThree() throws Exception {
        for (int i = 1; i <= 4; i++)
            try (ServerSocket free = new ServerSocket(0)) {
                addresses.put("cache-" + i, new Address("cache-" + i, "localhost", free.getLocalPort()));
            }
        for (int i = 1; i <= 3; i++) start("cache-" + i);
        eventually(() -> nodes.values().stream().allMatch(n -> n.view().serving() && n.view().map().nodes().size() == 3));
        client = newClient();
    }

    @AfterEach
    void stopAll() {
        if (client != null) client.close();
        nodes.values().forEach(CacheNode::close);
    }

    private void start(String id) throws Exception {
        Address a = addresses.get(id);
        List<Address> voters = List.of(addresses.get("cache-1"), addresses.get("cache-2"), addresses.get("cache-3"));
        nodes.put(id, new CacheNode(new NodeConfig(id, a.host(), a.port(), 0, voters, PASSWORD, 16 << 20, 4, "TINY_LFU", 2000, 500, 200,
                Membership.Settings.DEFAULT)));
    }

    private void crash(String id) {
        nodes.remove(id).close();
    }

    private CacheClient newClient() {
        return new CacheClient(CacheClient.Settings.of(addresses.values().stream().limit(3).map(a -> a.host() + ":" + a.port()).toList(), PASSWORD));
    }

    private static void eventually(Callable<Boolean> condition) throws Exception {
        long end = System.nanoTime() + 15_000_000_000L;
        while (!condition.call()) {
            if (System.nanoTime() > end) throw new AssertionError("did not become true in 15 seconds");
            Thread.sleep(20);
        }
    }

    private String keyOwnedBy(String id) {
        for (int i = 0; ; i++) if (client.map().primary("key" + i).id().equals(id)) return "key" + i;
    }

    private void fill(int n) throws Exception {
        for (int i = 0; i < n; i++) client.set("item" + i, utf8("value" + i), LONG);
        eventually(() -> copies() == 2 * n);
    }

    private int copies() {
        return nodes.values().stream().mapToInt(n -> n.store.size()).sum();
    }

    @Test
    void everyValueIsOnTwoNodesAndADeleteReachesBoth() throws Exception {
        fill(500);
        for (int i = 0; i < 500; i++) assertThat(client.get("item" + i).bytes()).isEqualTo(utf8("value" + i));
        assertThat(client.delete("item7")).isTrue();
        assertThat(copies()).isEqualTo(998);                    // no waiting: the delete came back only after the copy had confirmed
        assertThat(client.get("item7")).isNull();
        assertThat(client.moved.sum()).isZero();                // the client computes the owner itself
    }

    @Test
    void whenANodeCrashesItsValuesAreStillThere() throws Exception {
        fill(500);
        crash("cache-2");
        for (int i = 0; i < 500; i++) assertThat(client.get("item" + i)).as("item%d during the failover", i).isNotNull();
        eventually(() -> client.map().nodes().size() == 2);
        for (int i = 0; i < 500; i++) assertThat(client.get("item" + i)).as("item%d after the failover", i).isNotNull();
        eventually(() -> copies() == 1000);                     // and the lost copies were made again
        client.set("after", utf8("x"), LONG);
        assertThat(client.get("after")).isNotNull();
    }

    @Test
    void aNodeThatComesBackEmptyIsFilledAgain() throws Exception {
        fill(500);
        int before = nodes.get("cache-3").store.size();
        crash("cache-3");
        start("cache-3");                                       // at once: nobody noticed the absence
        eventually(() -> nodes.get("cache-3").store.size() == before);
        for (int i = 0; i < 500; i++) assertThat(client.get("item" + i)).isNotNull();
    }

    @Test
    void aNewNodeTakesItsShareWithoutAMiss() throws Exception {
        fill(1000);
        start("cache-4");
        eventually(() -> client.map().nodes().size() == 4 && copies() == 2000);
        assertThat(nodes.get("cache-4").store.size()).isBetween(250, 750);
        for (int i = 0; i < 1000; i++) assertThat(client.get("item" + i)).isNotNull();
    }

    @Test
    void aNodeThatLeavesInOrderHandsItsValuesOver() throws Exception {
        start("cache-4");
        eventually(() -> client.map().nodes().size() == 4);
        fill(500);
        nodes.remove("cache-4").leaveAndClose();
        eventually(() -> client.map().nodes().size() == 3);
        assertThat(copies()).isEqualTo(1000);                   // complete at the moment the process ends
    }

    @Test
    void aDeleteThatTheCopyDidNotConfirmIsReported() {
        String key = keyOwnedBy("cache-1");
        String copy = client.map().replica(key).id();
        client.set(key, utf8("v"), LONG);
        crash(copy);
        assertThatThrownBy(() -> client.delete(key)).isInstanceOf(CacheUnavailableException.class).hasMessageContaining("NOREPL");
    }

    @Test
    void whenTheMajorityIsGoneTheLastNodeRefusesAndTheApplicationGoesToTheDatabase() throws Exception {
        LoadingCache cache = new LoadingCache(client, LoadingCache.Settings.defaults());
        crash("cache-2");
        crash("cache-3");
        eventually(() -> !nodes.get("cache-1").view().serving());
        LoadingCache.Result r = cache.get(keyOwnedBy("cache-1"), k -> utf8("from the database"), Protection.FULL);
        assertThat(r.source()).isEqualTo(LoadingCache.Source.DIRECT);
        assertThat(r.value()).isEqualTo(utf8("from the database"));
    }

    @Test
    void twoProcessesAndAHundredCallersOneLoad() throws Exception {
        try (CacheClient otherClient = newClient(); var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<LoadingCache> processes = List.of(new LoadingCache(client, LoadingCache.Settings.defaults()),
                    new LoadingCache(otherClient, LoadingCache.Settings.defaults()));
            AtomicInteger loads = new AtomicInteger();
            List<Callable<LoadingCache.Result>> calls = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                LoadingCache mine = processes.get(i % 2);
                calls.add(() -> mine.get("wanted", k -> {
                    loads.incrementAndGet();
                    pause(200);
                    return utf8("v");
                }, Protection.LEASED));
            }
            for (var f : pool.invokeAll(calls)) assertThat(f.get().value()).isEqualTo(utf8("v"));
            assertThat(loads).hasValue(1);
        }
    }

    @Test
    void aSlowReaderCannotStoreWhatAWriterHasJustReplaced() throws Exception {
        LoadingCache cache = new LoadingCache(client, LoadingCache.Settings.defaults());
        CountDownLatch read = new CountDownLatch(1), written = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var slow = pool.submit(() -> cache.get("price", k -> {
                read.countDown();                     // the old price was read...
                try {
                    written.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return utf8("old");
            }, Protection.LEASED));
            read.await();
            cache.invalidate("price");                // ...then a writer committed the new one
            written.countDown();
            assertThat(slow.get(5, TimeUnit.SECONDS).value()).isEqualTo(utf8("old"));
        }
        assertThat(cache.counters.refusedStores.sum()).isEqualTo(1);
        assertThat(cache.get("price", k -> utf8("new"), Protection.LEASED).value()).isEqualTo(utf8("new"));
    }

    @Test
    void thingsThatDoNotExistAreRememberedToo() {
        LoadingCache cache = new LoadingCache(client, LoadingCache.Settings.defaults());
        for (int i = 0; i < 20; i++) assertThat(cache.get("nobody", k -> null, Protection.FULL).value()).isNull();
        assertThat(cache.counters.loads.sum()).isEqualTo(1);
    }

    @Test
    void aHotKeyMovesIntoTheApplication() throws Exception {
        LoadingCache cache = new LoadingCache(client, LoadingCache.Settings.defaults());
        long end = System.nanoTime() + 10_000_000_000L;
        while (cache.counters.near.sum() == 0 && System.nanoTime() < end) cache.get("star", k -> utf8("v"), Protection.FULL);
        assertThat(cache.counters.near.sum()).isPositive();
        assertThat(cache.counters.loads.sum()).isEqualTo(1);
    }

    @Test
    void aValueIsReloadedBeforeItExpiresAndNobodyWaits() throws Exception {
        var s = LoadingCache.Settings.defaults();
        LoadingCache cache = new LoadingCache(client, new LoadingCache.Settings(Duration.ofMillis(1500), s.absentTtl(), 0, 3, s.waitForOther(),
                s.maxConcurrentLoads(), s.loadQueueTime(), s.nearEntries(), s.nearTtl()));
        Protection early = new Protection(true, true, true, false);
        AtomicInteger foreground = new AtomicInteger();
        cache.get("k", k -> slowly("v"), early);
        long end = System.nanoTime() + 5_000_000_000L;
        while (System.nanoTime() < end) {
            if (cache.get("k", k -> slowly("v"), early).source() == LoadingCache.Source.LOADED) foreground.incrementAndGet();
            Thread.sleep(2);
        }
        assertThat(foreground).hasValue(0);
        assertThat(cache.counters.earlyRefreshes.sum()).isBetween(3L, 8L);
    }

    @Test
    void whenTheDatabaseIsFullTheRestIsRefusedQuickly() throws Exception {
        var s = LoadingCache.Settings.defaults();
        LoadingCache cache = new LoadingCache(client, new LoadingCache.Settings(s.ttl(), s.absentTtl(), 0.1, 1, s.waitForOther(), 2,
                Duration.ofMillis(50), 10, s.nearTtl()));
        AtomicInteger inside = new AtomicInteger(), most = new AtomicInteger(), refused = new AtomicInteger();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) {
                String key = "different" + i;
                pool.submit(() -> {
                    try {
                        cache.get(key, k -> {
                            most.accumulateAndGet(inside.incrementAndGet(), Math::max);
                            pause(500);
                            inside.decrementAndGet();
                            return utf8("v");
                        }, Protection.FULL);
                    } catch (LoadingCache.LoadRejectedException e) {
                        refused.incrementAndGet();
                    }
                });
            }
        }
        assertThat(most.get()).isLessThanOrEqualTo(2);
        assertThat(refused.get()).isEqualTo(18);
    }

    @Test
    void aStrangerGetsNothingAndABadCommandDoesNotEndTheConnection() throws Exception {
        Address a = addresses.get("cache-1");
        assertThatThrownBy(() -> new NodeConnection(a.host(), a.port(), "wrong-password-wrong", Duration.ofSeconds(1))).hasMessageContaining("WRONGPASS");
        try (NodeConnection noPassword = new NodeConnection(a.host(), a.port(), null, Duration.ofSeconds(1))) {
            assertThat(((RespError) noPassword.send(utf8("GET"), utf8("k")).get(2, TimeUnit.SECONDS)).code()).isEqualTo("NOAUTH");
        }
        try (NodeConnection c = new NodeConnection(a.host(), a.port(), PASSWORD, Duration.ofSeconds(1))) {
            String mine = keyOwnedBy("cache-1"), other = keyOwnedBy("cache-2");
            assertThat(((RespError) c.send(utf8("NOPE")).get()).code()).isEqualTo("ERR");
            assertThat(((RespError) c.send(utf8("GET")).get()).code()).isEqualTo("ERR");
            assertThat(((RespError) c.send(utf8("GET"), utf8("a b")).get()).code()).isEqualTo("ERR");
            assertThat(((RespError) c.send(utf8("GET"), utf8("x".repeat(251))).get()).code()).isEqualTo("ERR");
            assertThat(((RespError) c.send(utf8("SET"), utf8(mine), utf8("v"), utf8("PX"), utf8("-5")).get()).code()).isEqualTo("ERR");
            assertThat(((RespError) c.send(utf8("GOSSIP"), utf8("rubbish")).get()).code()).isEqualTo("ERR");
            assertThat(((RespError) c.send(utf8("GET"), utf8(other)).get()).message()).startsWith("MOVED localhost:" + addresses.get("cache-2").port());
            assertThat(c.send(utf8("PING")).get()).isEqualTo("PONG");
        }
    }

    private static byte[] slowly(String s) {
        pause(20);
        return utf8(s);
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
