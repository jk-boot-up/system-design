package com.jkbootup.leaderboard.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.leaderboard.TestClock;
import com.jkbootup.leaderboard.core.BoardWindow;
import com.jkbootup.leaderboard.core.BoardWindows;
import com.jkbootup.leaderboard.core.RankKey;
import com.jkbootup.leaderboard.core.ShardRouter;
import com.jkbootup.leaderboard.core.Standing;
import com.jkbootup.leaderboard.service.BoardService.Mode;
import com.jkbootup.leaderboard.service.BoardService.Source;
import com.jkbootup.leaderboard.service.ScoreService.Outcome;
import com.jkbootup.leaderboard.service.ScoreService.Run;
import com.jkbootup.leaderboard.store.ScoreLedger;
import com.jkbootup.leaderboard.store.ShardStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The whole service on real PostgreSQL and two real Redis servers; the jobs are called by hand, so every failure happens exactly where the test wants it. */
@Tag("containers")
@SpringBootTest(properties = {"leaderboard.token-secret=0123456789abcdef0123456789abcdef", "leaderboard.jobs=false", "leaderboard.top-cache=0ms",
        "leaderboard.redis-timeout=1s", "leaderboard.exact-up-to=20"})
@Timeout(120)
class LeaderboardIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");
    static final GenericContainer<?> A = redis(), B = redis();

    static {
        POSTGRES.start();
        A.start();
        B.start();
    }

    private static GenericContainer<?> redis() {
        return new GenericContainer<>("redis:8.4.8-alpine").withCommand("redis-server", "--save", "", "--appendonly", "no").withExposedPorts(6379);
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("leaderboard.redis-nodes", () -> A.getHost() + ":" + A.getMappedPort(6379) + "," + B.getHost() + ":" + B.getMappedPort(6379));
    }

    @TestConfiguration
    static class Time {
        @Bean @Primary TestClock testClock() { return new TestClock(); }
    }

    @Autowired TestClock clock;
    @Autowired ScoreService scores;
    @Autowired BoardService boards;
    @Autowired Projector projector;
    @Autowired Rebuilder rebuilder;
    @Autowired BoardCloser closer;
    @Autowired ShardStore store;
    @Autowired ShardRouter router;
    @Autowired ScoreLedger ledger;
    @Autowired JdbcClient db;

    /** Sorted sets expire in real time, so the tests start from the real day. */
    static final Instant START = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.DAYS).plus(Duration.ofHours(1));

    @BeforeEach
    void clean() throws Exception {
        clock.set(START);
        db.sql("TRUNCATE projection_outbox, board_best, final_standing, submission, player").update();
        db.sql("UPDATE board SET closed_at = NULL").update();
        redis("FLUSHALL");
        rebuilder.fillColdShards();
        assertThat(store.heads(day(), 1)).hasSize(4);
    }

    private static void redis(String... command) throws Exception {
        for (GenericContainer<?> r : List.of(A, B)) r.execInContainer(java.util.stream.Stream.concat(java.util.stream.Stream.of("redis-cli"), java.util.Arrays.stream(command)).toArray(String[]::new));
    }

    private BoardWindow day() { return boards.board("daily"); }

    private Outcome play(String player, long score) { return scores.submit(player, scores.startRun(player).token(), score); }

    private List<String> top(BoardWindow b) { return boards.top(b, 0, 10).rows().stream().map(r -> r.rank() + " " + r.standing().player() + " " + RankKey.score(r.standing().key())).toList(); }

    private static void refused(String code, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code).isEqualTo(code));
    }

    @Test
    void ofTwoEqualScoresTheEarlierIsAhead() {
        play("otto", 840);
        clock.advance(Duration.ofSeconds(5));
        play("mira", 840);
        play("zuri", 910);
        assertThat(top(day())).containsExactly("1 zuri 910", "2 otto 840", "3 mira 840");
        assertThat(boards.top(day(), 0, 10).source()).isEqualTo(Source.SHARDS);
        assertThat(boards.rank(day(), "mira", Mode.EXACT).rank()).isEqualTo(3);
    }

    @Test
    void aScoreCountsForTheDayTheWeekAndTheSeason() {
        assertThat(play("mira", 500).improved()).hasSize(3);
        assertThat(play("mira", 400).improved()).isEmpty();
        for (String b : List.of("daily", "weekly", "season")) assertThat(top(boards.board(b))).containsExactly("1 mira 500");
    }

    @Test
    void handingInTheSameRunAgainChangesNothing() {
        Run run = scores.startRun("mira");
        Outcome first = scores.submit("mira", run.token(), 700);
        clock.advance(Duration.ofSeconds(30));
        Outcome again = scores.submit("mira", run.token(), 700);
        assertThat(again.replayed()).isTrue();
        assertThat(again.submission()).isEqualTo(first.submission());
        refused("run-already-used", () -> scores.submit("mira", run.token(), 701));
        assertThat(db.sql("SELECT count(*) FROM submission").query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void twentyRetriesAtTheSameMomentCountOnce() throws Exception {
        Run run = scores.startRun("mira");
        List<Callable<Outcome>> calls = new ArrayList<>();
        for (int i = 0; i < 20; i++) calls.add(() -> scores.submit("mira", run.token(), 700));
        int fresh = 0;
        try (ExecutorService pool = Executors.newFixedThreadPool(20)) {
            for (Future<Outcome> f : pool.invokeAll(calls)) if (!f.get().replayed()) fresh++;
        }
        assertThat(fresh).isEqualTo(1);
        assertThat(ledger.outgoing()).isEqualTo(1);
    }

    @Test
    void aRunBelongsToOnePlayerAndANewerRunReplacesIt() {
        Run old = scores.startRun("mira");
        scores.startRun("otto");
        refused("run-of-somebody-else", () -> scores.submit("otto", old.token(), 10));
        scores.startRun("mira");
        refused("run-superseded", () -> scores.submit("mira", old.token(), 10));
        refused("run-invalid", () -> scores.submit("mira", "made-up", 10));
    }

    @Test
    void anImpossibleScoreWaitsForAModeratorAndThenCountsFromWhenItWasReached() {
        Run run = scores.startRun("mira");
        clock.advance(Duration.ofSeconds(10));
        Instant reached = clock.instant();
        Outcome o = scores.submit("mira", run.token(), 6_001);                       // 1000 + 10 x 500 = 6000 are possible
        assertThat(o.submission().status()).isEqualTo("QUARANTINED");
        assertThat(top(day())).isEmpty();
        clock.advance(Duration.ofMinutes(10));
        play("otto", 1000);
        assertThat(scores.waitingForReview()).hasSize(1);
        assertThat(scores.review(run.runId(), true).improved()).hasSize(3);
        assertThat(top(day())).containsExactly("1 mira 6001", "2 otto 1000");
        assertThat(day().reachedAt(boards.rank(day(), "mira", Mode.EXACT).standing().key())).isEqualTo(reached.truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
        assertThat(scores.review(run.runId(), true).replayed()).isTrue();
        refused("already-reviewed", () -> scores.review(run.runId(), false));
    }

    @Test
    void aRejectedScoreNeverAppears() {
        Run run = scores.startRun("mira");
        scores.submit("mira", run.token(), 99_999);
        scores.review(run.runId(), false);
        assertThat(scores.waitingForReview()).isEmpty();
        assertThat(top(day())).isEmpty();
    }

    @Test
    void aBannedPlayerLeavesTheBoardsAndCannotReturn() {
        play("mira", 900);
        play("otto", 800);
        Run before = scores.startRun("mira");
        assertThat(scores.ban("mira")).isEqualTo(3);
        assertThat(top(day())).containsExactly("1 otto 800");
        refused("player-banned", () -> scores.startRun("mira"));
        refused("player-banned", () -> scores.submit("mira", before.token(), 950));
        projector.deliverBatch();                                                    // the outbox still holds the old score AND the ban
        assertThat(top(day())).containsExactly("1 otto 800");
        assertThat(ledger.outgoing()).isZero();
    }

    /** The process dies after the commit and before Redis heard of it: the note in the outbox is all that is left, and it is enough. */
    @Test
    void aScoreWhoseDeliveryWasLostArrivesFromTheOutbox() throws Exception {
        play("mira", 900);
        for (int s = 0; s < 4; s++) redis("DEL", "lb:{s" + s + "}:" + day().id(), "lb:{s" + s + "}:" + boards.board("weekly").id());
        assertThat(top(day())).isEmpty();
        assertThat(projector.deliverBatch()).isEqualTo(1);
        assertThat(top(day())).containsExactly("1 mira 900");
        assertThat(projector.deliverBatch()).isZero();
    }

    @Test
    void anOldNoteDeliveredLateDoesNotLowerANewerBest() {
        play("mira", 300);
        Instant then = clock.instant();
        clock.advance(Duration.ofSeconds(9));
        play("mira", 900);
        projector.deliverBatch();
        ledger.enqueue(router.shardOf("mira"), "SCORE", "mira", 300, then, then);      // the relay died after applying and before deleting
        projector.deliverBatch();
        assertThat(top(day())).containsExactly("1 mira 900");
    }

    @Test
    void whenRedisLosesEverythingTheDatabaseAnswersAndTheShardsAreFilledAgain() throws Exception {
        for (int i = 0; i < 300; i++) play("p" + i, 100 + i);
        play("cheat", 1000);
        scores.ban("cheat");
        List<String> before = top(day());
        redis("FLUSHALL");
        assertThat(boards.top(day(), 0, 10).source()).isEqualTo(Source.DATABASE);
        assertThat(top(day())).isEqualTo(before);
        assertThat(boards.rank(day(), "p100", Mode.EXACT)).satisfies(r -> {
            assertThat(r.rank()).isEqualTo(200);
            assertThat(r.source()).isEqualTo(Source.DATABASE);
        });
        assertThat(boards.around(day(), "p100", 2).neighbours().above()).extracting(Standing::player).containsExactly("p102", "p101");

        assertThat(rebuilder.fillColdShards()).isEqualTo(900);                       // 300 players on three boards
        assertThat(boards.top(day(), 0, 10).source()).isEqualTo(Source.SHARDS);
        assertThat(top(day())).isEqualTo(before);
        projector.deliverBatch();                                                    // the old score of the banned player is still in here
        store.raise("cheat", List.of(new ShardStore.Entry(day(), 1)));
        assertThat(top(day())).isEqualTo(before);
        assertThat(rebuilder.fillColdShards()).isZero();
    }

    @Test
    void scoresAreTakenWhileARedisIsFrozen() {
        var docker = org.testcontainers.DockerClientFactory.instance().client();
        String onB = java.util.stream.IntStream.range(0, 50).mapToObj(i -> "p" + i).filter(p -> router.shardOf(p) % 2 == 1).findFirst().orElseThrow();
        docker.pauseContainerCmd(B.getContainerId()).exec();
        try {
            assertThat(play(onB, 640).submission().status()).isEqualTo("RANKED");
            assertThat(boards.top(day(), 0, 10)).satisfies(t -> {
                assertThat(t.source()).isEqualTo(Source.DATABASE);
                assertThat(t.rows()).hasSize(1);
            });
            projector.deliverBatch();
            assertThat(ledger.outgoing()).isEqualTo(1);                              // kept, because its shard cannot be reached
        } finally {
            docker.unpauseContainerCmd(B.getContainerId()).exec();
        }
        for (int i = 0; i < 50 && store.reachable().size() < 4; i++) sleep();
        projector.deliverBatch();
        assertThat(ledger.outgoing()).isZero();
        assertThat(boards.top(day(), 0, 10).source()).isEqualTo(Source.SHARDS);
        assertThat(top(day())).containsExactly("1 " + onB + " 640");
    }

    private static void sleep() {
        try { Thread.sleep(100); } catch (InterruptedException e) { throw new IllegalStateException(e); }
    }

    @Test
    void sqlShardsAndEstimateAgreeOnTheRank() {
        SplittableRandom random = new SplittableRandom(8);
        for (int i = 0; i < 400; i++) play("p" + i, random.nextInt(60));              // many ties, all within the same second: ordered by id
        boards.summarise();
        List<Standing> all = ledger.top(day().id(), 1000);
        for (int i = 0; i < 400; i += 11) {
            Standing s = all.get(i);
            assertThat(boards.rank(day(), s.player(), Mode.EXACT).rank()).isEqualTo(i + 1);
            assertThat(ledger.countAhead(day().id(), s)).isEqualTo(i);
        }
        assertThat(boards.rank(day(), all.get(5).player(), Mode.AUTO).margin()).isZero();
        assertThat(boards.rank(day(), all.get(399).player(), Mode.AUTO).margin()).isEqualTo(1.0);
        assertThat(boards.players(day())).hasValue(400);
    }

    @Test
    void afterMidnightANewBoardBeginsAndTheOldOneIsClosedOnce() throws Exception {
        for (String p : List.of("mira", "otto", "zuri", "kenji")) {
            play(p, 500);
            clock.advance(Duration.ofSeconds(1));
        }
        BoardWindow yesterday = day();
        clock.set(yesterday.end().plusSeconds(1));
        assertThat(top(day())).isEmpty();
        play("kenji", 100);
        assertThat(top(day())).containsExactly("1 kenji 100");
        assertThat(closer.closeOne()).isEmpty();                                      // still in its grace time
        assertThat(boards.top(yesterday, 0, 10).source()).isEqualTo(Source.DATABASE);

        clock.advance(Duration.ofSeconds(60));
        List<Callable<Boolean>> nodes = new ArrayList<>();
        for (int i = 0; i < 6; i++) nodes.add(() -> closer.closeOne().filter(yesterday.id()::equals).isPresent());
        int closed = 0;
        try (ExecutorService pool = Executors.newFixedThreadPool(6)) {
            for (Future<Boolean> f : pool.invokeAll(nodes)) if (f.get()) closed++;
        }
        assertThat(closed).isEqualTo(1);
        assertThat(boards.top(yesterday, 0, 10)).satisfies(t -> {
            assertThat(t.source()).isEqualTo(Source.FINAL);
            assertThat(t.rows()).extracting(BoardService.Row::medal).containsExactly("GOLD", "SILVER", "BRONZE", null);
            assertThat(t.rows().getFirst().standing().player()).isEqualTo("mira");
        });
    }

    @Test
    void aCrashWhileClosingLeavesNothingBehind() {
        play("mira", 500);
        BoardWindow yesterday = day();
        clock.set(yesterday.end().plusSeconds(120));
        // An archive row that is already there makes the transaction fail after its first insert, like a process that dies in the middle.
        db.sql("INSERT INTO final_standing (board_id, place, player_id, sort_key) VALUES (?, 1, 'ghost', 1)").param(yesterday.id()).update();
        assertThatThrownBy(() -> closer.closeOne()).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(ledger.isClosed(yesterday.id())).isFalse();
        db.sql("DELETE FROM final_standing").update();
        assertThat(closer.closeOne()).contains(yesterday.id());
        assertThat(ledger.finalStandings(yesterday.id(), 10)).hasSize(1);
    }

    @Test
    void aReviewAfterTheDayWasClosedCountsOnlyForTheBoardsThatAreOpen() {
        // Pick a day whose week goes on, whatever weekday the test runs on.
        BoardWindow week = boards.board("weekly");
        if (!week.contains(clock.instant().plus(Duration.ofDays(1)))) clock.set(week.start().plus(Duration.ofHours(1)));
        Run run = scores.startRun("mira");
        scores.submit("mira", run.token(), 50_000);
        BoardWindow yesterday = day();
        clock.set(yesterday.end().plusSeconds(120));
        assertThat(closer.closeOne()).contains(yesterday.id());
        assertThat(scores.review(run.runId(), true).improved()).doesNotContain(yesterday.id()).hasSize(2);
        assertThat(ledger.finalStandings(yesterday.id(), 10)).isEmpty();
    }

    @Test
    void twoRelaysShareTheWorkWithoutDoingItTwice() throws Exception {
        for (int i = 0; i < 700; i++) play("p" + i, i % 900);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> one = pool.submit(projector::deliverBatch), two = pool.submit(projector::deliverBatch);
            assertThat(one.get() + two.get()).isLessThanOrEqualTo(700);
        }
        while (projector.deliverBatch() > 0) { /* the rest */ }
        assertThat(ledger.outgoing()).isZero();
        assertThat(store.samples(day(), 0.5).stream().mapToLong(s -> s.size()).sum()).isEqualTo(700);
    }
}
