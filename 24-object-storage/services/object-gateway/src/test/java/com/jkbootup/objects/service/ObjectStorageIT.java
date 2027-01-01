package com.jkbootup.objects.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.objects.core.Lister;
import com.jkbootup.objects.core.MemoryBudget;
import com.jkbootup.objects.core.Stripe;
import com.jkbootup.objects.maintenance.Auditor;
import com.jkbootup.objects.maintenance.Maintenance;
import com.jkbootup.objects.maintenance.Repairer;
import com.jkbootup.objects.nodes.NodeDirectory;
import com.jkbootup.objects.nodes.ShardStore.ShardId;
import com.jkbootup.objects.nodes.ShardStore.StorageNodeRef;
import com.jkbootup.objects.store.MetadataStore;
import com.jkbootup.objects.store.MetadataStore.Bucket;
import com.jkbootup.objects.store.MetadataStore.Draft;
import com.jkbootup.objects.store.MetadataStore.Version;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The gateway on a real PostgreSQL, with storage nodes that fail on command. The schedule is off: each test runs the job it is about. */
@Tag("containers")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {"objects.maintenance=false", "objects.node-token=test", "objects.stripe-bytes=65536", "objects.small-limit=1024",
        "objects.min-part-bytes=1000", "objects.hedge-after=60ms", "objects.straggler-grace=100ms", "objects.delete-grace=0s", "objects.lost-after=10m", "objects.down-after=1m",
        "objects.nodes=1=a=http://n1,2=a=http://n2,3=a=http://n3,4=b=http://n4,5=b=http://n5,6=c=http://n6,7=c=http://n7"})
@Timeout(60)
class ObjectStorageIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine").withStartupTimeout(java.time.Duration.ofMinutes(4));   // a busy computer needs more than the usual minute
    static { POSTGRES.start(); }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @TestConfiguration
    static class Fakes { @Bean @Primary FakeNodes fakeNodes() { return new FakeNodes(); } }

    @Autowired FakeNodes fake;
    @Autowired MetadataStore metadata;
    @Autowired ObjectService objects;
    @Autowired Repairer repairer;
    @Autowired Auditor auditor;
    @Autowired Maintenance maintenance;
    @Autowired NodeDirectory nodes;
    @Autowired MemoryBudget budget;
    @Autowired JdbcClient db;
    private Bucket bucket;
    private final Random random = new Random(1);

    @BeforeEach
    void clean() {
        db.sql("truncate bucket, blob, gc_task, job_lease, repair_task cascade").update();
        db.sql("update storage_node set status = 'UP', draining = false, last_seen = now()").update();
        fake.reset();
        for (int n = 1; n <= 7; n++) nodes.trust(n);
        nodes.refresh();
        bucket = metadata.createBucket("test", "alice", false);
    }

    private byte[] bytes(int n) { byte[] b = new byte[n]; random.nextBytes(b); return b; }
    private static Draft draft(String key) { return new Draft(key, "text/plain", "", null, false, null); }
    private Version put(String key, byte[] d) throws IOException { return put(draft(key), d); }
    private Version put(Draft draft, byte[] d) throws IOException { return objects.put(bucket, draft, new ObjectService.Upload(new ByteArrayInputStream(d), d.length, null, null)); }
    private byte[] get(Version v, long from, long to) throws IOException { var out = new ByteArrayOutputStream(); objects.copy(v, from, to, out, () -> { }); return out.toByteArray(); }
    private byte[] get(String key) throws IOException { Version v = metadata.latest(bucket.id(), key).orElseThrow(); return get(v, 0, v.size()); }
    private List<Stripe> stripes(Version v) { return metadata.stripes(metadata.parts(v.id()).getFirst().blob(), 0, 99); }
    private String blobState(Version v) { return db.sql("select b.state from blob b join object_part p on p.blob_id = b.id where p.version_id = ?").param(v.id()).query(String.class).single(); }

    /** Two rounds of silence: down, then given up. */
    private void lose(int... which) {
        for (int n : which) fake.down.add(n);
        db.sql("update storage_node set last_seen = now() - interval '1 hour'").update();
        maintenance.watch();
    }

    @Test
    void storesSmallAndLargeAndReadsAnyRange() throws IOException {
        for (int size : new int[] {0, 1, 1024, 1025, 65_536, 65_537, 300_000}) {
            byte[] d = bytes(size);
            Version v = put("k" + size, d);
            assertThat(get("k" + size)).isEqualTo(d);
            for (int i = 0; i < 20 && size > 0; i++) {
                int a = random.nextInt(size), b = a + 1 + random.nextInt(size - a);
                assertThat(get(v, a, b)).isEqualTo(java.util.Arrays.copyOfRange(d, a, b));
            }
        }
        assertThat(stripes(metadata.latest(bucket.id(), "k1024").orElseThrow()).getFirst().k()).isEqualTo(1);
        assertThat(stripes(metadata.latest(bucket.id(), "k300000").orElseThrow())).hasSize(5).allMatch(s -> s.missing() == 0);
        assertThat(budget.free()).isEqualTo(67_108_864);
    }

    @Test
    void aRangeReadsOnlyTheShardsItNeeds() throws IOException {
        Version v = put("k", bytes(65_536));
        fake.reads.clear();
        get(v, 20_000, 20_010);
        assertThat(fake.reads).containsExactly(1);
    }

    @Test
    void everyPairOfNodesMayBeOffAndReadsStillWork() throws IOException {
        byte[] large = bytes(200_000), small = bytes(900);
        put("large", large);
        put("small", small);
        for (int a = 1; a <= 7; a++) for (int b = a + 1; b <= 7; b++) {
            fake.down.addAll(List.of(a, b));
            assertThat(get("large")).isEqualTo(large);
            assertThat(get("small")).isEqualTo(small);
            fake.down.clear();
            for (int n = 1; n <= 7; n++) nodes.trust(n);
        }
        fake.down.addAll(List.of(4, 5, 6));
        assertThatThrownBy(() -> get("large")).isInstanceOf(IOException.class).hasMessageContaining("only 3 of the 4");
    }

    @Test
    void aSlowNodeDoesNotSlowTheReader() throws IOException {
        byte[] d = bytes(65_536);
        Version v = put("k", d);
        fake.delay.put(stripes(v).getFirst().nodes()[2], 3000L);
        long t = System.nanoTime();
        assertThat(get("k")).isEqualTo(d);
        assertThat((System.nanoTime() - t) / 1_000_000).isLessThan(1500);
    }

    @Test
    void aWriteWithADeadNodeUsesTheSpare() throws IOException {
        fake.down.add(4);
        Version v = put("k", bytes(65_536));
        assertThat(stripes(v).getFirst().missing()).isZero();
        assertThat(stripes(v).getFirst().nodes()).doesNotContain(4).doesNotHaveDuplicates();
    }

    @Test
    void aWriteWithFiveShardsIsAcceptedAndCompletedLater() throws IOException {
        fake.down.addAll(List.of(4, 5));
        byte[] d = bytes(65_536);
        Version v = put("k", d);
        assertThat(stripes(v).getFirst().missing()).isEqualTo(1);
        assertThat(metadata.repairs().waiting()).isEqualTo(1);
        fake.down.clear();
        for (int n = 1; n <= 7; n++) nodes.trust(n);
        assertThat(repairer.runDue()).isEqualTo(1);
        assertThat(stripes(v).getFirst().missing()).isZero();
        assertThat(get("k")).isEqualTo(d);
    }

    @Test
    void aWriteThatCannotReachItsQuorumFailsAndLeavesTheOldObject() throws IOException {
        byte[] old = bytes(65_536);
        put("k", old);
        fake.down.addAll(List.of(1, 4, 6));
        assertThatThrownBy(() -> put("k", bytes(65_536))).isInstanceOf(ApiException.class).extracting("status").isEqualTo(503);
        fake.down.clear();
        for (int n = 1; n <= 7; n++) nodes.trust(n);
        assertThat(get("k")).isEqualTo(old);
        maintenance.clean();
        assertThat(fake.total()).isEqualTo(6);                         // the shards of the failed write are gone
    }

    @Test
    void aLostNodeIsRebuiltFromTheOthers() throws IOException {
        List<byte[]> all = new ArrayList<>();
        for (int i = 0; i < 12; i++) { all.add(bytes(i % 3 == 0 ? 500 : 100_000)); put("k" + i, all.get(i)); }
        int held = fake.shards(6);
        assertThat(held).isPositive();
        lose(6);
        assertThat(metadata.repairs().waiting()).isEqualTo(held);
        assertThat(repairer.runDue()).isEqualTo(held);
        assertThat(metadata.repairs().waiting()).isZero();
        assertThat(db.sql("select count(*) from stripe where nodes @> array[6]").query(Long.class).single()).isZero();
        fake.down.addAll(List.of(1, 5));                               // the stripes are at full strength again: two more may go
        for (int i = 0; i < 12; i++) assertThat(get("k" + i)).isEqualTo(all.get(i));
    }

    @Test
    void theWeakestStripeIsRepairedFirst() throws IOException {
        Version weak = put("weak", bytes(65_536)), other = put("other", bytes(65_536));
        Stripe w = stripes(weak).getFirst(), o = stripes(other).getFirst();
        metadata.addRepair(o.blob(), 0, 0, "TEST", 1);
        metadata.addRepair(w.blob(), 0, 0, "TEST", 0);
        assertThat(metadata.claimRepairs(1, Duration.ofSeconds(5)).getFirst().blob()).isEqualTo(w.blob());
        assertThat(metadata.claimRepairs(5, Duration.ofSeconds(5))).hasSize(1);      // the claimed one is not given out twice
    }

    @Test
    void threeSilentNodesAreANetworkProblemAndStartNoRepairs() throws IOException {
        put("k", bytes(65_536));
        lose(1, 4, 6);
        assertThat(metadata.nodes()).filteredOn(n -> n.status().equals("LOST")).isEmpty();
        assertThat(metadata.nodes()).filteredOn(n -> n.status().equals("DOWN")).hasSize(3);
        assertThat(metadata.repairs().waiting()).isZero();
    }

    @Test
    void aNodeThatComesBackInTimeCostsNoCopying() throws IOException {
        put("k", bytes(65_536));
        lose(4);
        assertThat(metadata.repairs().waiting()).isEqualTo(1);
        fake.down.clear();
        maintenance.watch();
        nodes.trust(4);
        assertThat(repairer.runDue()).isZero();
        assertThat(metadata.repairs().waiting()).isZero();
        assertThat(fake.total()).isEqualTo(6);
    }

    @Test
    void damageFoundByAReadIsHealedInPlace() throws IOException {
        byte[] d = bytes(65_536);
        Version v = put("k", d);
        Stripe s = stripes(v).getFirst();
        ShardId id = new ShardId(s.blob(), 0, 1);
        fake.damage(s.nodes()[1], id);
        assertThat(get("k")).isEqualTo(d);
        assertThat(repairer.runDue()).isEqualTo(1);
        assertThat(fake.check(new StorageNodeRef(s.nodes()[1], ""), List.of(id))).isEmpty();
        assertThat(stripes(v).getFirst().nodes()).isEqualTo(s.nodes());
    }

    @Test
    void damageFoundByAScrubIsHealedToo() throws IOException {
        Version v = put("k", bytes(65_536));
        Stripe s = stripes(v).getFirst();
        fake.damage(s.nodes()[5], new ShardId(s.blob(), 0, 5));        // a parity shard, which no healthy read would ever touch
        maintenance.collectDamage();
        assertThat(repairer.runDue()).isEqualTo(1);
    }

    @Test
    void theAuditFindsMissingShardsAndOrphans() throws IOException {
        Version v = put("k", bytes(65_536));
        Stripe s = stripes(v).getFirst();
        fake.data.get(s.nodes()[0]).clear();
        fake.put(new StorageNodeRef(3, ""), new ShardId(UUID.randomUUID(), 0, 0), new byte[] {1}, 0, 1, 0, false);
        UUID running = UUID.randomUUID();
        metadata.beginBlob(running);
        fake.put(new StorageNodeRef(3, ""), new ShardId(running, 0, 0), new byte[] {1}, 0, 1, 0, false);
        assertThat(auditor.run()).isEqualTo(new Auditor.Report(6, 1, 1, Set.of()));
        assertThat(fake.data.get(3)).containsKey(new ShardId(running, 0, 0));       // an upload in progress is not garbage
        assertThat(repairer.runDue()).isEqualTo(1);
        assertThat(auditor.run()).isEqualTo(new Auditor.Report(6, 0, 0, Set.of()));
        fake.down.add(3);
        assertThat(auditor.run().silent()).containsExactly(3);                      // silence is not "nothing found"
    }

    @Test
    void aDrainedNodeEndsEmpty() throws IOException {
        byte[] d = bytes(300_000);
        put("k", d);
        int held = fake.shards(5);
        metadata.drain(5, true);
        nodes.refresh();
        assertThat(metadata.addRepairsForNode(5, "DRAIN")).isEqualTo(held);
        assertThat(repairer.runDue()).isEqualTo(held);
        assertThat(fake.shards(5)).isZero();
        put("new", bytes(300_000));
        assertThat(fake.shards(5)).isZero();
        assertThat(get("k")).isEqualTo(d);
    }

    @Test
    void aCrashBetweenDataAndCommitLeavesNoTrace() throws IOException {
        UUID blob = UUID.randomUUID();
        metadata.beginBlob(blob);                                      // what a gateway did before it died ...
        fake.put(new StorageNodeRef(2, ""), new ShardId(blob, 0, 0), new byte[] {1}, 0, 1, 0, false);
        assertThat(maintenance.clean()).isZero();                      // ... is left alone while the upload could still be running
        db.sql("update blob set created_at = now() - interval '2 days'").update();
        assertThat(maintenance.clean()).isEqualTo(7);
        assertThat(fake.total()).isZero();
        assertThat(db.sql("select count(*) from blob").query(Long.class).single()).isZero();
    }

    @Test
    void anUploadThatWasCleanedUpCannotCommitAnyMore() {
        UUID blob = UUID.randomUUID();
        metadata.beginBlob(blob);
        metadata.abandonBlob(blob);
        assertThatThrownBy(() -> metadata.commit(bucket, draft("k"), new MetadataStore.Stored(blob, 0, "e", List.of()), Duration.ZERO)).isInstanceOf(ApiException.class);
        assertThat(metadata.latest(bucket.id(), "k")).isEmpty();
    }

    @Test
    void aDeleteWaitsForANodeThatIsOff() throws IOException {
        put("k", bytes(65_536));
        metadata.delete(bucket, "k", null, Duration.ZERO);
        metadata.delete(bucket, "k", null, Duration.ZERO);
        fake.down.add(4);
        maintenance.clean();
        assertThat(fake.total()).isEqualTo(fake.shards(4));
        fake.down.clear();
        db.sql("update gc_task set not_before = now()").update();
        maintenance.clean();
        assertThat(fake.total()).isZero();
        assertThat(metadata.gcWaiting()).isZero();
    }

    @Test
    void readersOfTheOldObjectFinishDuringTheGrace() throws IOException {
        byte[] d = bytes(200_000);
        Version old = put("k", d);
        var out = new ByteArrayOutputStream();
        objects.copy(old, 0, old.size(), new java.io.FilterOutputStream(out) {
            boolean replaced;
            @Override public void write(byte[] b) throws IOException {
                if (!replaced) { replaced = true; metadata.commit(bucket, draft("k"), empty(), Duration.ofMinutes(5)); maintenance.clean(); }
                out.write(b);
            }
        }, () -> { });
        assertThat(out.toByteArray()).isEqualTo(d);
        assertThat(get("k")).isEmpty();
    }

    private MetadataStore.Stored empty() { UUID b = UUID.randomUUID(); metadata.beginBlob(b); return new MetadataStore.Stored(b, 0, "empty", List.of()); }

    @Test
    void ofTwentyCreatorsExactlyOneWins() throws Exception {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var work = IntStream.range(0, 20).mapToObj(i -> (Callable<Boolean>) () -> {
                try { put(new Draft("lock", "text/plain", "", null, true, null), new byte[] {(byte) i}); return true; } catch (ApiException e) { assertThat(e.status).isEqualTo(412); return false; }
            }).toList();
            int won = 0;
            for (var f : pool.invokeAll(work)) if (f.get()) won++;
            assertThat(won).isEqualTo(1);
        }
        maintenance.clean();
        assertThat(fake.total()).isEqualTo(3);
    }

    @Test
    void aCounterUpdatedWithIfMatchLosesNoUpdate() throws Exception {
        put("counter", "0".getBytes());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var work = IntStream.range(0, 5).mapToObj(i -> (Callable<Void>) () -> {
                for (int done = 0; done < 5; ) {
                    Version v = metadata.latest(bucket.id(), "counter").orElseThrow();
                    try {
                        int n = Integer.parseInt(new String(get(v, 0, v.size())));
                        put(new Draft("counter", "text/plain", "", v.etag(), false, null), Integer.toString(n + 1).getBytes());
                        done++;
                    } catch (ApiException | IOException e) { /* somebody was faster: read again */ }
                }
                return null;
            }).toList();
            for (var f : pool.invokeAll(work)) f.get();
        }
        assertThat(new String(get("counter"))).isEqualTo("25");
    }

    @Test
    void aRepeatedPutWithTheSameKeyMakesOneVersion() throws IOException {
        bucket = metadata.createBucket("versioned", "alice", true);
        Draft d = new Draft("k", "text/plain", "", null, false, "request-1");
        assertThat(put(d, new byte[] {1}).id()).isEqualTo(put(d, new byte[] {1}).id());
        assertThat(metadata.history(bucket.id(), "k")).hasSize(1);
    }

    @Test
    void versionsAreKeptAndADeleteCanBeUndone() throws IOException {
        bucket = metadata.createBucket("versioned", "alice", true);
        Version one = put("k", new byte[] {1}), two = put("k", new byte[] {2});
        metadata.delete(bucket, "k", null, Duration.ZERO);
        assertThat(metadata.page(bucket.id(), new Lister.Range("", true, null, 10))).isEmpty();
        assertThat(get(metadata.version(bucket.id(), "k", one.id()).orElseThrow(), 0, 1)).containsExactly(1);
        Version marker = metadata.latest(bucket.id(), "k").orElseThrow();
        assertThat(marker.deleteMarker()).isTrue();
        metadata.delete(bucket, "k", marker.id(), Duration.ZERO);
        assertThat(get("k")).containsExactly(2);
        assertThat(blobState(two)).isEqualTo("LIVE");
    }

    @Test
    void partsBecomeOneObjectAndCompletingTwiceIsHarmless() throws IOException {
        UUID up = metadata.createUpload(bucket, "big", "video/mp4");
        byte[] a = bytes(100_000), b = bytes(70_000), c = bytes(10), wrong = bytes(5000);
        List<String> tags = new ArrayList<>();
        part(up, 2, wrong);
        part(up, 9, bytes(2000));                                      // uploaded and then not listed
        for (byte[] p : List.of(a, b, c)) tags.add(part(up, tags.size() + 1, p));
        Version v = objects.complete(bucket, up, List.of(1, 2, 3), tags);
        assertThat(v.etag()).endsWith("-3");
        assertThat(objects.complete(bucket, up, List.of(1, 2, 3), tags).id()).isEqualTo(v.id());
        assertThat(get(v, 99_990, 170_005)).hasSize(70_015).startsWith(java.util.Arrays.copyOfRange(a, 99_990, 100_000)).endsWith(java.util.Arrays.copyOf(c, 5));
        maintenance.clean();
        assertThat(db.sql("select count(*) from blob").query(Long.class).single()).isEqualTo(3);
        assertThatThrownBy(() -> part(up, 4, c)).isInstanceOf(ApiException.class);
    }

    private String part(UUID up, int n, byte[] d) throws IOException { return objects.putPart(up, n, new ObjectService.Upload(new ByteArrayInputStream(d), d.length, null, null)); }

    @Test
    void badPartListsAreRefusedAndAnAbortCleansUp() throws IOException {
        UUID up = metadata.createUpload(bucket, "big", "video/mp4");
        String one = part(up, 1, bytes(10)), two = part(up, 2, bytes(10));
        assertThatThrownBy(() -> objects.complete(bucket, up, List.of(1, 2), List.of(one, two))).extracting("code").isEqualTo("EntityTooSmall");
        assertThatThrownBy(() -> objects.complete(bucket, up, List.of(2, 1), List.of(two, one))).extracting("code").isEqualTo("InvalidPartOrder");
        assertThatThrownBy(() -> objects.complete(bucket, up, List.of(1), List.of(two))).extracting("code").isEqualTo("InvalidPart");
        metadata.abort(up);
        maintenance.clean();
        assertThat(fake.total()).isZero();
    }

    @Test
    void aWrongDigestOrAShortBodyIsNotStored() {
        assertThatThrownBy(() -> objects.put(bucket, draft("k"), new ObjectService.Upload(new ByteArrayInputStream(new byte[5]), 5, "AAAA", null))).extracting("code").isEqualTo("BadDigest");
        assertThatThrownBy(() -> objects.put(bucket, draft("k"), new ObjectService.Upload(new ByteArrayInputStream(new byte[5]), 9, null, null))).extracting("code").isEqualTo("IncompleteBody");
        assertThat(metadata.latest(bucket.id(), "k")).isEmpty();
    }

    @Test
    void aListingShowsAWriteAtOnceAndKeepsByteOrder() throws IOException {
        for (String k : List.of("b", "a/2", "a/1", "Z", "é", "\uD83D\uDE00", "\uFFFD")) put(k, new byte[] {1});
        assertThat(metadata.page(bucket.id(), new Lister.Range("", true, null, 10)).stream().map(Version::key)).containsExactly("Z", "a/1", "a/2", "b", "é", "\uFFFD", "\uD83D\uDE00");
    }

    @Test
    void theFeedWaitsForARunningTransactionInsteadOfPassingIt() throws Exception {
        put("first", new byte[] {1});
        assertThat(metadata.events(bucket.id(), null, 10)).extracting(MetadataStore.Event::key).containsExactly("first");
        try (var c = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            c.setAutoCommit(false);
            c.createStatement().execute("insert into bucket_event (bucket_id, type, key, version_id, size, etag) values (" + bucket.id() + ", 'ObjectCreated', 'slow', 1, 1, 'x')");
            put("fast", new byte[] {1});
            assertThat(metadata.events(bucket.id(), null, 10)).extracting(MetadataStore.Event::key).containsExactly("first");
            c.commit();
        }
        assertThat(metadata.events(bucket.id(), null, 10)).extracting(MetadataStore.Event::key).containsExactly("first", "slow", "fast");
        String cursor = metadata.events(bucket.id(), null, 2).getLast().cursor();
        assertThat(metadata.events(bucket.id(), cursor, 10)).extracting(MetadataStore.Event::key).containsExactly("fast");
    }

    @Test
    void aBucketWithObjectsCannotBeDeleted() throws IOException {
        put("k", new byte[] {1});
        assertThatThrownBy(() -> metadata.deleteBucket(bucket.id())).extracting("code").isEqualTo("BucketNotEmpty");
        metadata.delete(bucket, "k", null, Duration.ZERO);
        metadata.deleteBucket(bucket.id());
        assertThat(metadata.bucket("test")).isEmpty();
        assertThatThrownBy(() -> put("k", new byte[] {1})).extracting("code").isEqualTo("NoSuchBucket");
    }
}
