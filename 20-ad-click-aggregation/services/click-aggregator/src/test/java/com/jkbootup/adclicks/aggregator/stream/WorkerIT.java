package com.jkbootup.adclicks.aggregator.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.adclicks.aggregator.Settings;
import com.jkbootup.adclicks.aggregator.core.Checkpoint;
import com.jkbootup.adclicks.aggregator.core.Click;
import com.jkbootup.adclicks.aggregator.core.Clicks;
import com.jkbootup.adclicks.aggregator.core.Routing;
import com.jkbootup.adclicks.aggregator.core.SplitTable.AdSplit;
import com.jkbootup.adclicks.aggregator.replay.ReplayCommand;
import com.jkbootup.adclicks.aggregator.store.CheckpointStore;
import com.jkbootup.adclicks.aggregator.store.Checkpoints;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The whole path on real stores: Kafka in, PostgreSQL out, with the failures that matter. */
@Tag("containers")
@Timeout(180)
class WorkerIT {
    private static final int PARTITIONS = 4;
    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.0").withEnv("KAFKA_HEAP_OPTS", "-Xms256m -Xmx256m");
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");
    private static Settings settings;
    private static HikariDataSource db;
    private static CheckpointStore store;
    private static KafkaProducer<String, byte[]> producer;

    /** A process in the sense of these tests: a worker on its own thread, and what ended it. */
    private record Running(Worker worker, Thread thread, AtomicReference<Throwable> end) {
        void stop() throws InterruptedException {
            worker.stop();
            thread.join(30_000);
            assertThat(thread.isAlive()).isFalse();
        }
    }

    @BeforeAll
    static void start() throws Exception {
        KAFKA.start();
        POSTGRES.start();
        settings = Settings.from(Map.of("KAFKA_BOOTSTRAP", KAFKA.getBootstrapServers(), "RAW_PARTITIONS", "" + PARTITIONS, "WATERMARK_DELAY_MS", "1000",
                "QUIET_MS", "1000", "FLUSH_MS", "200", "CLICKS_PER_PARTITION", "100", "WORKER_NAME", "test"));
        HikariConfig c = new HikariConfig();
        c.setJdbcUrl(POSTGRES.getJdbcUrl());
        c.setUsername(POSTGRES.getUsername());
        c.setPassword(POSTGRES.getPassword());
        c.setMaximumPoolSize(6);
        c.setConnectionTimeout(2_000);
        c.setValidationTimeout(1_000);
        c.addDataSourceProperty("socketTimeout", "3");
        db = new HikariDataSource(c);
        Flyway.configure().dataSource(db).load().migrate();
        Topics.ensure(settings, (short) 1);
        Topics.ensure(settings, (short) 1);                 // a second start finds them there
        store = new CheckpointStore(db);
        Properties p = new Properties();
        p.put("bootstrap.servers", KAFKA.getBootstrapServers());
        p.put("acks", "all");
        producer = new KafkaProducer<>(p, new StringSerializer(), new ByteArraySerializer());
    }

    @AfterAll
    static void stop() {
        if (producer != null) producer.close();
        if (db != null) db.close();
        POSTGRES.stop();
        KAFKA.stop();
    }

    /** Each test begins at the present end of the log, as if nothing had been there before. */
    @BeforeEach
    void beginAtTheEndOfTheLog() throws Exception {
        sql("TRUNCATE click_minute, click_rejected_minute, partition_progress, poison_record, replay_run, replay_minute, replay_rejected_minute, published_minute");
        try (KafkaConsumer<String, byte[]> c = new KafkaConsumer<>(settings.consumer("setup"), new StringDeserializer(), new ByteArrayDeserializer())) {
            List<TopicPartition> all = new ArrayList<>();
            for (int i = 0; i < PARTITIONS; i++) all.add(new TopicPartition(Settings.RAW, i));
            for (var e : c.endOffsets(all).entrySet()) {
                sql("INSERT INTO partition_progress (source_partition, next_offset) VALUES (" + e.getKey().partition() + ", " + e.getValue() + ")");
            }
        }
    }

    // ---------- exactly once ----------

    /** The process dies after the database has committed and before it could do anything else: the classic moment for counting twice. */
    @Test
    void aCrashRightAfterTheCommitCountsNothingTwice() throws Exception {
        send(clicks("crash", 2_000));
        AtomicBoolean crash = new AtomicBoolean(true);
        Running first = run(new Checkpoints() {
            @Override
            public CheckpointStore.Progress claim(int partition, String owner) throws SQLException {
                return store.claim(partition, owner);
            }

            @Override
            public void save(Checkpoint c) throws SQLException {
                if (!crash.get()) throw new SQLException("dead");
                store.save(c);
                if (c.clicks() > 0) {
                    crash.set(false);
                    throw new IllegalStateException("killed");
                }
            }
        });
        first.thread.join(60_000);
        assertThat(first.end.get()).hasMessageContaining("killed");
        assertThat(counted()).as("something was saved before the crash").isPositive();

        Running second = run(store);
        await(() -> counted() >= 2_000);
        Thread.sleep(1_000);
        second.stop();
        assertThat(counted()).isEqualTo(2_000);
        assertThat(number("SELECT sum(spend_micros) FROM click_minute")).isEqualTo(2_000 * 500_000L);
    }

    /** The same crash with counts and position in two transactions. This is why the design does not do that. */
    @Test
    void withTheCountsAndThePositionInTwoTransactionsTheSameCrashCountsTwice() throws Exception {
        sql("CREATE TABLE IF NOT EXISTS two_step (clicks bigint NOT NULL)");
        sql("TRUNCATE two_step");
        send(clicks("twostep", 500));
        AtomicBoolean crash = new AtomicBoolean(true);
        Checkpoints twoSteps = new Checkpoints() {
            @Override
            public CheckpointStore.Progress claim(int partition, String owner) throws SQLException {
                return store.claim(partition, owner);
            }

            @Override
            public void save(Checkpoint c) throws SQLException {
                sql("INSERT INTO two_step VALUES (" + c.clicks() + ")");
                if (c.clicks() > 0 && crash.compareAndSet(true, false)) throw new IllegalStateException("killed between the two steps");
                store.save(new Checkpoint(c.partition(), c.epoch(), c.expectedOffset(), c.nextOffset(), c.watermark(), c.maxReceivedAt(), Map.of(), Map.of(), List.of()));
            }
        };
        Running first = run(twoSteps);
        first.thread.join(60_000);
        Running second = run(twoSteps);
        await(() -> number("SELECT sum(clicks) FROM two_step") > 500);
        second.stop();
        assertThat(number("SELECT sum(clicks) FROM two_step")).isGreaterThan(500);
    }

    @Test
    void anOldOwnerCanNoLongerWrite() throws Exception {
        var old = store.claim(0, "old");
        var present = store.claim(0, "present");
        assertThat(present.epoch()).isEqualTo(old.epoch() + 1);
        assertThatThrownBy(() -> store.save(checkpoint(old, 5))).isInstanceOf(CheckpointStore.Fenced.class);
        assertThat(counted()).isZero();
        store.save(checkpoint(present, 5));
        assertThat(counted()).isEqualTo(5);
    }

    @Test
    void aCheckpointThatIsSentAgainBecauseTheAnswerWasLostIsSavedOnce() throws Exception {
        Checkpoint c = checkpoint(store.claim(1, "w"), 7);
        store.save(c);
        store.save(c);
        assertThat(counted()).isEqualTo(7);
    }

    // ---------- several workers ----------

    @Test
    void workersShareThePartitionsAndTheOthersTakeOverWhenOneLeaves() throws Exception {
        List<Click> all = clicks("share", 6_000);
        Running one = run(store), two = run(store);
        send(all.subList(0, 3_000));
        await(() -> number("SELECT count(DISTINCT source_partition) FROM partition_progress WHERE epoch > 0") == PARTITIONS && counted() >= 3_000);
        one.stop();
        send(all.subList(3_000, 6_000));
        await(() -> counted() >= 6_000);
        two.stop();
        assertThat(counted()).isEqualTo(6_000);
        assertThat(number("SELECT max(epoch) FROM partition_progress")).as("at least one partition changed hands").isGreaterThan(1);
    }

    // ---------- a store is down ----------

    @Test
    void whenPostgresHangsReadingStopsAndNothingIsLost() throws Exception {
        Running w = run(store);
        send(clicks("before", 300));
        await(() -> counted() == 300);
        var docker = DockerClientFactory.instance().client();
        docker.pauseContainerCmd(POSTGRES.getContainerId()).exec();
        try {
            send(clicks("during", 700));
            Thread.sleep(6_000);
            assertThat(w.thread.isAlive()).as("the worker waits, it does not die").isTrue();
        } finally {
            docker.unpauseContainerCmd(POSTGRES.getContainerId()).exec();
        }
        await(() -> counted() == 1_000);
        Thread.sleep(500);
        w.stop();
        assertThat(counted()).isEqualTo(1_000);
    }

    // ---------- event time, late clicks, replay ----------

    @Test
    void lateClicksAreLeftOutOfTheLiveBillAndAddedByAReplay() throws Exception {
        long minute = (System.currentTimeMillis() / 60_000 - 20) * 60_000;
        List<Click> onTime = new ArrayList<>(), late = new ArrayList<>();
        for (int i = 0; i < 100; i++) onTime.add(Clicks.at("on" + i, "late.ad" + i % 5, "d" + i, minute + i * 100));
        for (int i = 0; i < 10; i++) late.add(Clicks.received(Clicks.at("late" + i, "late.ad1", "e" + i, minute + i * 100), System.currentTimeMillis()));
        Running w = run(store);
        send(onTime);
        await(() -> counted() == 100 && number("SELECT coalesce(min(watermark_ms), 0) FROM partition_progress") > minute + 60_000);
        send(late);
        await(() -> number("SELECT coalesce(sum(clicks), 0) FROM click_rejected_minute WHERE reason = 'LATE'") == 10);

        String[] range = {"--from", java.time.Instant.ofEpochMilli(minute).toString(), "--to", java.time.Instant.ofEpochMilli(minute + 60_000).toString()};
        assertThat(ReplayCommand.run(settings, db, range)).isZero();
        assertThat(number("SELECT sum(clicks) FROM ad_minute WHERE ad_id = 'late.ad1'")).isEqualTo(30);
        assertThat(number("SELECT count(*) FROM ad_minute WHERE source = 'STREAM'")).isZero();
        assertThat(counted()).as("the live counts are still there as they were").isEqualTo(100);
        assertThat(number("SELECT coalesce(sum(clicks), 0) FROM ad_rejected_minute")).isZero();

        assertThat(ReplayCommand.run(settings, db, range)).as("a second run gives the same").isZero();
        assertThat(number("SELECT clicks_after - clicks_before FROM replay_run ORDER BY run_id DESC LIMIT 1")).isZero();
        w.stop();
    }

    @Test
    void aReplayThatChangesTooMuchIsHeldAndOneOfAnOpenMinuteIsRefused() throws Exception {
        long minute = (System.currentTimeMillis() / 60_000 - 40) * 60_000;      // a replay reads the whole log, so no other test may use this minute
        List<Click> farm = new ArrayList<>();
        for (int i = 0; i < 80; i++) farm.add(Clicks.at("farm" + i, "farm.ad" + i, "one-device", minute + i * 100));
        Running w = run(store);
        send(farm);
        await(() -> counted() == 80 && number("SELECT coalesce(min(watermark_ms), 0) FROM partition_progress") > minute + 60_000);
        w.stop();
        String from = java.time.Instant.ofEpochMilli(minute).toString(), to = java.time.Instant.ofEpochMilli(minute + 60_000).toString();
        String open = java.time.Instant.ofEpochMilli(minute + 60 * 60_000).toString();
        assertThat(ReplayCommand.run(settings, db, new String[] {"--from", from, "--to", open})).isEqualTo(2);
        assertThat(ReplayCommand.run(settings, db, new String[] {"--from", from, "--to", to})).isEqualTo(3);
        assertThat(number("SELECT sum(clicks) FROM ad_minute")).as("readers still see the live counts").isEqualTo(80);
        assertThat(ReplayCommand.run(settings, db, new String[] {"--from", from, "--to", to, "--force"})).isZero();
        assertThat(number("SELECT coalesce(sum(clicks), 0) FROM ad_minute")).isZero();
        assertThat(number("SELECT sum(clicks) FROM ad_rejected_minute WHERE reason = 'DEVICE_FARM'")).isEqualTo(80);
    }

    // ---------- unusual input ----------

    @Test
    void anUnreadableRecordIsPutAsideAndTheRestIsCounted() throws Exception {
        send(clicks("good", 10));
        producer.send(new ProducerRecord<>(Settings.RAW, 2, System.currentTimeMillis(), "x", "not a click".getBytes())).get();
        send(clicks("more", 10));
        Running w = run(store);
        await(() -> counted() == 20 && number("SELECT count(*) FROM poison_record") == 1);
        w.stop();
        assertThat(number("SELECT length(payload) FROM poison_record")).isEqualTo(11);
    }

    @Test
    void aHotAdIsSplitAndTheDecisionIsPublished() throws Exception {
        long start = System.currentTimeMillis() / 10_000 * 10_000 - 20_000;
        List<Click> burst = new ArrayList<>();
        for (int i = 0; i < 5_000; i++) burst.add(Clicks.at("h" + i, "hot.star", "d" + i, start + i));
        burst.add(Clicks.at("h-next", "hot.star", "next", start + 10_000));
        Running w = run(store);
        await(() -> number("SELECT count(*) FROM partition_progress WHERE epoch > 0") == PARTITIONS);
        send(burst);
        AdSplit split = waitForSplit("hot.star");
        w.stop();
        assertThat(split.newest()).as("500 clicks a second at 100 per partition, but there are only four").isEqualTo(4);
        assertThat(split.splitsAt(start)).isEqualTo(1);
    }

    private static AdSplit waitForSplit(String ad) {
        try (KafkaConsumer<String, byte[]> c = new KafkaConsumer<>(settings.consumer("reader"), new StringDeserializer(), new ByteArrayDeserializer())) {
            TopicPartition tp = new TopicPartition(Settings.SPLITS, 0);
            c.assign(List.of(tp));
            c.seekToBeginning(List.of(tp));
            long end = System.currentTimeMillis() + 60_000;
            while (System.currentTimeMillis() < end) {
                for (var r : c.poll(Duration.ofMillis(200))) if (r.key().equals(ad)) return ClickCodec.JSON.readValue(r.value(), AdSplit.class);
            }
        }
        throw new AssertionError("no decision for " + ad);
    }

    // ---------- tools ----------

    private static List<Click> clicks(String prefix, int n) {
        long now = System.currentTimeMillis();
        List<Click> list = new ArrayList<>();
        for (int i = 0; i < n; i++) list.add(Clicks.at(prefix + i, prefix + ".ad" + i % 40, prefix + "-d" + i, now));
        return list;
    }

    private static void send(List<Click> clicks) {
        for (Click c : clicks) {
            producer.send(new ProducerRecord<>(Settings.RAW, Routing.home(c.adId(), PARTITIONS), c.receivedAt(), c.adId(), ClickCodec.write(c)));
        }
        producer.flush();
    }

    private static Checkpoint checkpoint(CheckpointStore.Progress p, int clicks) {
        return new Checkpoint(p.partition(), p.epoch(), p.nextOffset(), p.nextOffset() + clicks, 1, 1,
                Map.of(new Checkpoint.AdMinute(Clicks.T0, "x.y"), new Checkpoint.Tally(clicks, clicks)), Map.of(), List.of());
    }

    private static Running run(Checkpoints checkpoints) {
        Worker w = new Worker(settings, checkpoints, new SimpleMeterRegistry(), System::currentTimeMillis);
        AtomicReference<Throwable> end = new AtomicReference<>();
        Thread t = Thread.ofPlatform().start(() -> {
            try (w) {
                w.run();
            } catch (Throwable e) {
                end.set(e);
            }
        });
        return new Running(w, t, end);
    }

    private static long counted() {
        return number("SELECT coalesce(sum(clicks), 0) FROM click_minute");
    }

    private static long number(String query) {
        try (Connection c = db.getConnection(); var s = c.createStatement(); var r = s.executeQuery(query)) {
            r.next();
            return r.getLong(1);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void sql(String statement) throws SQLException {
        try (Connection c = db.getConnection(); var s = c.createStatement()) {
            s.execute(statement);
        }
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long end = System.currentTimeMillis() + 90_000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > end) throw new AssertionError("waited 90 s in vain; counted " + counted());
            Thread.sleep(100);
        }
    }
}
