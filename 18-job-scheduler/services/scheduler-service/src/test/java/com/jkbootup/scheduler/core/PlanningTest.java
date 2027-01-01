package com.jkbootup.scheduler.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** The small decisions: what to do after an outage, how long to wait, what may start, who owns what. */
class PlanningTest {
    @Nested
    class Misfires {
        private final Schedule hourly = Schedule.of("0 * * * *", "UTC", null);
        private final Instant due = Instant.parse("2027-01-01T01:00:00Z"), now = Instant.parse("2027-01-01T05:20:00Z");
        private final Duration grace = Duration.ofSeconds(5);

        private MisfirePlanner.Plan plan(MisfirePolicy p, int max) { return MisfirePlanner.plan(hourly, due, now, p, grace, max); }

        @Test
        void onTimeIsOneRunUnderEveryPolicy() {
            for (MisfirePolicy p : MisfirePolicy.values()) {
                var plan = MisfirePlanner.plan(hourly, due, due.plusMillis(12), p, grace, 10);
                assertThat(plan.fires()).containsExactly(due);
                assertThat(plan.dropped()).isZero();
                assertThat(plan.next()).contains(Instant.parse("2027-01-01T02:00:00Z"));
            }
        }

        @Test
        void fireOnceRunsTheLatestMissedTimeOnly() {
            var p = plan(MisfirePolicy.FIRE_ONCE, 10);
            assertThat(p.fires()).containsExactly(Instant.parse("2027-01-01T05:00:00Z"));
            assertThat(p.dropped()).isEqualTo(4);
            assertThat(p.lastDropped()).isEqualTo("2027-01-01T04:00:00Z");
            assertThat(p.next()).contains(Instant.parse("2027-01-01T06:00:00Z"));
        }

        @Test
        void fireAllRunsEachMissedTimeUpToTheLimitAndKeepsTheNewest() {
            assertThat(plan(MisfirePolicy.FIRE_ALL, 10).fires()).hasSize(5).isSorted();
            var p = plan(MisfirePolicy.FIRE_ALL, 2);
            assertThat(p.fires()).containsExactly(Instant.parse("2027-01-01T04:00:00Z"), Instant.parse("2027-01-01T05:00:00Z"));
            assertThat(p.dropped()).isEqualTo(3);
            assertThat(p.lastDropped()).isEqualTo("2027-01-01T03:00:00Z");
        }

        @Test
        void skipRunsNothingLate() {
            var p = plan(MisfirePolicy.SKIP, 10);
            assertThat(p.fires()).isEmpty();
            assertThat(p.dropped()).isEqualTo(5);
            assertThat(p.lastDropped()).isEqualTo("2027-01-01T05:00:00Z");
        }

        @Test
        void aMissedOneOffJobIsFinishedEitherWay() {
            Schedule once = Schedule.of(null, "UTC", due);
            assertThat(MisfirePlanner.plan(once, due, now, MisfirePolicy.FIRE_ONCE, grace, 1)).satisfies(p -> { assertThat(p.fires()).containsExactly(due); assertThat(p.next()).isEmpty(); });
            assertThat(MisfirePlanner.plan(once, due, now, MisfirePolicy.SKIP, grace, 1).fires()).isEmpty();
        }

        @Test
        void aYearOfMissedSecondsIsPlannedQuickly() {
            Schedule everySecond = Schedule.of("* * * * * *", "UTC", null);
            Instant later = due.plus(Duration.ofDays(365));
            long t = System.nanoTime();
            var p = MisfirePlanner.plan(everySecond, due, later, MisfirePolicy.FIRE_ONCE, Duration.ofMillis(100), 1);
            assertThat(p.fires()).containsExactly(later);
            assertThat(p.next()).contains(later.plusSeconds(1));
            assertThat(Duration.ofNanos(System.nanoTime() - t)).isLessThan(Duration.ofSeconds(5));
        }
    }

    @Nested
    class Retries {
        private final Backoff b = new Backoff(Duration.ofMillis(100), Duration.ofSeconds(10));

        @Test
        void theCeilingDoublesUntilTheCap() {
            assertThat(List.of(1, 2, 3, 7, 8, 1_000).stream().map(n -> b.ceiling(n).toMillis()).toList()).containsExactly(100L, 200L, 400L, 6_400L, 10_000L, 10_000L);
        }

        @Test
        void theDelayStaysBelowTheCeiling() {
            Random r = new Random(1);
            for (int n = 1; n < 20; n++) for (int i = 0; i < 200; i++) assertThat(b.delay(n, r)).isBetween(Duration.ZERO, b.ceiling(n));
        }

        /** 1000 callers fail together and come back for a fourth try. How many arrive in the busiest 10 milliseconds? These numbers are in decision record 0008. */
        @Test
        void jitterBreaksUpTheCrowd() {
            assertThat(busiest(false)).isEqualTo(1_000);
            int jittered = busiest(true);
            System.out.println("busiest 10 ms without jitter 1000 callers, with full jitter " + jittered);
            assertThat(jittered).isLessThan(60);
        }

        private int busiest(boolean jitter) {
            Random r = new Random(18);
            Map<Long, Integer> buckets = new HashMap<>();
            for (int c = 0; c < 1_000; c++) {
                long t = 0;
                for (int n = 1; n <= 3; n++) t += jitter ? b.delay(n, r).toMillis() : b.ceiling(n).toMillis();
                buckets.merge(t / 10, 1, Integer::sum);
            }
            return buckets.values().stream().max(Integer::compare).orElseThrow();
        }

        @Test
        void eachEndLeadsToTheRightState() {
            Random r = new Random(1);
            assertThat(AttemptEnd.SUCCEEDED.apply(1, 3, b, r).state()).isEqualTo(TaskState.SUCCEEDED);
            assertThat(AttemptEnd.FAILED.apply(2, 3, b, r).state()).isEqualTo(TaskState.READY);
            assertThat(AttemptEnd.FAILED.apply(3, 3, b, r).state()).isEqualTo(TaskState.FAILED);
            assertThat(AttemptEnd.LEASE_EXPIRED.apply(3, 3, b, r).state()).isEqualTo(TaskState.FAILED);
            assertThat(AttemptEnd.FAILED_FOR_GOOD.apply(1, 3, b, r).state()).isEqualTo(TaskState.FAILED);
            assertThat(AttemptEnd.RELEASED.apply(3, 3, b, r)).isEqualTo(new AttemptEnd.Next(TaskState.READY, Duration.ZERO, 2));
        }
    }

    @Nested
    class Graphs {
        @Test
        void layersCanRunSideBySide() {
            Dag d = new Dag(Map.of("extract", List.of(), "clean", List.of("extract"), "count", List.of("extract"), "report", List.of("clean", "count")));
            assertThat(d.layers()).hasSize(3);
            assertThat(d.layers().get(1)).containsExactlyInAnyOrder("clean", "count");
            assertThat(d.descendants("clean")).containsExactly("report");
            assertThat(d.descendants("extract")).containsExactlyInAnyOrder("clean", "count", "report");
        }

        @Test
        void aCycleIsRefusedAndNamed() {
            assertThatThrownBy(() -> new Dag(Map.of("a", List.of("c"), "b", List.of("a"), "c", List.of("b"), "free", List.of())))
                    .hasMessageContaining("cycle").hasMessageMatching(".*(a -> c -> b -> a|b -> a -> c -> b|c -> b -> a -> c).*");
            assertThatThrownBy(() -> new Dag(Map.of("a", List.of("a")))).hasMessageContaining("a -> a");
            assertThatThrownBy(() -> new Dag(Map.of("a", List.of("ghost")))).hasMessageContaining("unknown task 'ghost'");
        }

        @Test
        void randomGraphsKeepTheOrder() {
            Random r = new Random(3);
            for (int n = 0; n < 200; n++) {
                Map<String, Set<String>> g = new HashMap<>();
                int size = 1 + r.nextInt(30);
                for (int i = 0; i < size; i++) { Set<String> deps = new HashSet<>(); for (int j = 0; j < i; j++) if (r.nextInt(5) == 0) deps.add("t" + j); g.put("t" + i, deps); }
                Set<String> done = new HashSet<>();
                for (List<String> layer : new Dag(g).layers()) { layer.forEach(t -> assertThat(done).containsAll(g.get(t))); done.addAll(layer); }
                assertThat(done).hasSize(size);
            }
        }
    }

    @Nested
    class Ownership {
        @Test
        void targetsAlwaysCoverAllShards() {
            for (int nodes = 1; nodes <= 100; nodes++) assertThat(FairShare.target(64, nodes) * nodes).isGreaterThanOrEqualTo(64);
            assertThat(FairShare.change(64, 64, 2)).isEqualTo(-32);
            assertThat(FairShare.change(0, 64, 3)).isEqualTo(22);
        }

        @Test
        void jobsSpreadEvenlyOverShardsAndOverTheirWindow() {
            Random r = new Random(5);
            int[] shards = new int[Shards.COUNT], tenths = new int[10];
            for (int i = 0; i < 64_000; i++) {
                UUID id = Uuid7.next(1_800_000_000_000L + i, r);
                assertThat(id.version()).isEqualTo(7);
                shards[Shards.of(id)]++;
                tenths[(int) (Shards.spreadMillis(id, 60_000) / 6_000)]++;
            }
            for (int s : shards) assertThat(s).isBetween(850, 1_150);
            for (int s : tenths) assertThat(s).isBetween(6_000, 6_800);
            assertThat(Shards.spreadMillis(UUID.randomUUID(), 0)).isZero();
        }

        @Test
        void identifiersGrowWithTime() {
            Random r = new Random(5);
            assertThat(Uuid7.next(1_000, r).toString()).isLessThan(Uuid7.next(1_001, r).toString());
        }
    }
}
