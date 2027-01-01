package com.jkbootup.judge.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.judge.core.Scoreboard.Attempt;
import com.jkbootup.judge.core.Scoreboard.Cell;
import com.jkbootup.judge.core.TestPlan.Chunk;
import com.jkbootup.judge.core.TestPlan.Decision;
import com.jkbootup.judge.core.TestPlan.Progress;
import com.jkbootup.judge.core.TestPlan.State;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CoreTest {
    static final Instant START = Instant.parse("2026-06-01T10:00:00Z");

    // ---------- fair order ----------
    @Test void oneTaskOvertakesABacklogOfTwoHundred() {
        FairShare<String> q = new FairShare<>();
        for (int i = 0; i < 200; i++) q.add("greedy", "g" + i, 1, FairShare.PRACTICE);
        for (int i = 0; i < 10; i++) q.next();
        q.add("newcomer", "n", 1, FairShare.PRACTICE);
        List<String> next = List.of(q.next().orElseThrow(), q.next().orElseThrow());
        assertThat(next).contains("n");
    }

    @Test void contestWorkGetsFourTurnsForEveryPracticeTurn() {
        FairShare<String> q = new FairShare<>();
        for (int i = 0; i < 400; i++) { q.add("contest", "c", 1, FairShare.CONTEST); q.add("practice", "p", 1, FairShare.PRACTICE); }
        int contest = 0;
        for (int i = 0; i < 100; i++) if (q.next().orElseThrow().equals("c")) contest++;
        assertThat(contest).isBetween(79, 81);
    }

    @Test void nobodyStarvesUnderAStreamOfNewPeople() {
        FairShare<String> q = new FairShare<>();
        for (int i = 0; i < 20; i++) q.add("patient", "patient" + i, 1, 1);
        int served = 0;
        for (int i = 0; i < 2000; i++) {
            q.add("new" + i, "x", 1, 1);
            if (q.next().orElseThrow().startsWith("patient")) served++;
        }
        // At 2 newcomers for each virtual step the backlog still moves: every flow with waiting work advances by its share.
        assertThat(served).isGreaterThan(0);
        for (int i = 0; i < 3000 && q.size() > 0; i++) q.next();
        assertThat(q.size()).isZero();
    }

    @Test void twoBusyFlowsNeverDriftApartByMoreThanOneTaskEach() {
        Random random = new Random(29);
        for (int round = 0; round < 200; round++) {
            FairShare<Double> q = new FairShare<>();
            double[] served = new double[2];
            for (int i = 0; i < 100; i++) for (int f = 0; f < 2; f++) { double cost = 1 + random.nextInt(5); q.add("f" + f, f == 0 ? cost : -cost, cost, 1); }
            for (int i = 0; i < 80; i++) {
                double c = q.next().orElseThrow();
                served[c > 0 ? 0 : 1] += Math.abs(c);
                assertThat(Math.abs(served[0] - served[1])).isLessThanOrEqualTo(10);      // the bound of start-time fair queueing: the largest cost of each
            }
        }
    }

    @Test void anIdleTimeIsNotSavedUp() {
        FairShare<String> q = new FairShare<>();
        for (int i = 0; i < 50; i++) { q.add("busy", "b", 1, 1); q.next(); }
        for (int i = 0; i < 10; i++) { q.add("back", "back", 1, 1); q.add("busy", "b", 1, 1); }
        int back = 0;
        for (int i = 0; i < 10; i++) if (q.next().orElseThrow().equals("back")) back++;
        assertThat(back).isBetween(4, 6);
    }

    // ---------- test plan ----------
    @ParameterizedTest @CsvSource({"1,5,1", "5,5,1", "6,5,2", "10,5,2", "11,5,3", "3,1,3"})
    void chunksCoverEveryTestOnce(int tests, int perTask, int chunks) {
        List<Chunk> split = TestPlan.split(tests, perTask);
        assertThat(split).hasSize(chunks);
        assertThat(split.stream().mapToInt(Chunk::size).sum()).isEqualTo(tests);
        for (int i = 1; i < split.size(); i++) assertThat(split.get(i).first()).isEqualTo(split.get(i - 1).last() + 1);
    }

    @Test void aFailureHighUpWaitsForTheLowerTests() {
        Chunk low = new Chunk(0, 1, 5), high = new Chunk(1, 6, 10);
        Map<Integer, Verdict> failed = Map.of(7, Verdict.WRONG_ANSWER);
        assertThat(TestPlan.decide(List.of(new Progress(low, State.OPEN), new Progress(high, State.DONE)), failed)).isEmpty();
        assertThat(TestPlan.decide(List.of(new Progress(low, State.DONE), new Progress(high, State.DONE)), failed)).contains(new Decision(Verdict.WRONG_ANSWER, 7));
    }

    @Test void aFailureLowDownDecidesAtOnce() {
        Chunk low = new Chunk(0, 1, 5), high = new Chunk(1, 6, 10);
        assertThat(TestPlan.decide(List.of(new Progress(low, State.DONE), new Progress(high, State.CANCELLED)), Map.of(3, Verdict.TIME_LIMIT))).contains(new Decision(Verdict.TIME_LIMIT, 3));
    }

    /** Whatever order the runners finish in, the answer is the one a single runner would have given. */
    @Test void theOrderOfTheRunnersNeverChangesTheVerdict() {
        Random random = new Random(1729);
        for (int round = 0; round < 3000; round++) {
            int tests = 1 + random.nextInt(20);
            Map<Integer, Verdict> truth = new TreeMap<>();
            for (int t = 1; t <= tests; t++) if (random.nextInt(8) == 0) truth.put(t, Verdict.values()[1 + random.nextInt(5)]);
            Decision expected = truth.isEmpty() ? new Decision(Verdict.ACCEPTED, null) : new Decision(truth.values().iterator().next(), truth.keySet().iterator().next());
            List<Chunk> order = new ArrayList<>(TestPlan.split(tests, 1 + random.nextInt(6)));
            Map<Integer, State> state = new HashMap<>();
            order.forEach(c -> state.put(c.no(), State.OPEN));
            List<Chunk> plan = List.copyOf(order);
            Collections.shuffle(order, random);
            Map<Integer, Verdict> seen = new HashMap<>();
            Optional<Decision> decision = Optional.empty();
            for (Chunk c : order) {
                if (state.get(c.no()) == State.CANCELLED) continue;
                state.put(c.no(), State.DONE);
                truth.entrySet().stream().filter(e -> e.getKey() >= c.first() && e.getKey() <= c.last()).findFirst().ifPresent(e -> {
                    seen.put(e.getKey(), e.getValue());
                    plan.stream().filter(p -> p.no() > c.no() && state.get(p.no()) == State.OPEN).forEach(p -> state.put(p.no(), State.CANCELLED));
                });
                decision = TestPlan.decide(plan.stream().map(p -> new Progress(p, state.get(p.no()))).toList(), seen);
                if (decision.isPresent()) break;
            }
            assertThat(decision).contains(expected);
        }
    }

    // ---------- scoreboard ----------
    static Attempt at(long id, int minute, Verdict v) { return new Attempt(id, START.plus(Duration.ofMinutes(minute)), v); }

    @Test void wrongAttemptsBeforeTheAcceptedOneCost() {
        Cell c = Scoreboard.cell(List.of(at(3, 50, Verdict.ACCEPTED), at(1, 10, Verdict.WRONG_ANSWER), at(2, 20, Verdict.COMPILE_ERROR), at(4, 60, Verdict.WRONG_ANSWER)), START, null);
        assertThat(c).isEqualTo(new Cell(1, 50, 0));
    }

    @Test void aFaultOfTheJudgeCostsNothing() {
        assertThat(Scoreboard.cell(List.of(at(1, 5, Verdict.INTERNAL_ERROR)), START, null)).isEqualTo(new Cell(0, null, 0));
    }

    @Test void afterTheFreezeTheVerdictIsHidden() {
        var attempts = List.of(at(1, 10, Verdict.WRONG_ANSWER), at(2, 95, Verdict.ACCEPTED));
        assertThat(Scoreboard.cell(attempts, START, START.plus(Duration.ofMinutes(90)))).isEqualTo(new Cell(1, null, 1));
        assertThat(Scoreboard.cell(attempts, START, null)).isEqualTo(new Cell(1, 95, 0));
    }

    @Test void aCellDoesNotDependOnTheOrderOfTheVerdicts() {
        Random random = new Random(7);
        for (int i = 0; i < 500; i++) {
            List<Attempt> a = new ArrayList<>();
            for (int k = 0; k < 6; k++) a.add(at(k, random.nextInt(100), random.nextInt(5) == 0 ? null : Verdict.values()[random.nextInt(8)]));
            Cell c = Scoreboard.cell(a, START, null);
            Collections.shuffle(a, random);
            assertThat(Scoreboard.cell(a, START, null)).isEqualTo(c);
        }
    }

    @Test void moreSolvedWinsThenLessPenaltyAndEqualsShareARank() {
        var rows = Scoreboard.rank(Map.of("ana", Map.of("A", new Cell(1, 30, 0)), "ben", Map.of("A", new Cell(0, 50, 0)), "eve", Map.of("A", new Cell(0, 10, 0), "B", new Cell(5, 90, 0)),
                "dan", Map.of("A", new Cell(9, null, 0))), 20);
        assertThat(rows).extracting(r -> r.rank() + " " + r.user() + " " + r.solved() + " " + r.penalty()).containsExactly("1 eve 2 200", "2 ana 1 50", "2 ben 1 50", "4 dan 0 0");
    }

    // ---------- similarity ----------
    static final String ORIGINAL = """
            import java.util.*;
            public class Main {
                public static void main(String[] args) {
                    Scanner in = new Scanner(System.in);
                    int n = in.nextInt(); long top = Long.MIN_VALUE; int lines = 0, last = 0;
                    for (int day = 1; day <= n; day++) { long level = in.nextLong(); if (level > top) { top = level; lines++; last = day; } }
                    System.out.println(lines + " " + last);
                }
            }""";

    @Test void newNamesAndCommentsDoNotHideACopy() {
        String disguised = "// my own idea\n" + ORIGINAL.replace("top", "highest").replace("lines", "cnt").replace("level", "w").replace("day", "i").replace("; ", ";   /* hm */\n");
        assertThat(Fingerprints.of(Language.JAVA, disguised)).isEqualTo(Fingerprints.of(Language.JAVA, ORIGINAL));
    }

    @Test void anotherSolutionIsNotSuspicious() {
        String other = """
                import java.io.*;
                class Main {
                    static int count(StreamTokenizer t, int left, double best, int seen, int when, int now) throws IOException {
                        if (left == 0) { System.out.printf("%d %d%n", seen, when); return seen; }
                        t.nextToken();
                        boolean higher = seen == 0 || t.nval > best;
                        return count(t, left - 1, higher ? t.nval : best, higher ? seen + 1 : seen, higher ? now : when, now + 1);
                    }
                    public static void main(String... a) throws IOException { var t = new StreamTokenizer(System.in); t.nextToken(); count(t, (int) t.nval, 0, 0, 0, 1); }
                }""";
        var prints = List.of(new Fingerprints.Print(1, "ana", Fingerprints.of(Language.JAVA, ORIGINAL)), new Fingerprints.Print(2, "ben", Fingerprints.of(Language.JAVA, other)));
        assertThat(Fingerprints.similar(prints, 0.5)).isEmpty();
    }

    @Test void aCopiedPartIsFoundInsideALargerProgram() {
        String wrapped = ORIGINAL.replace("public static void main", "static long unused(long a, long b) { while (b != 0) { long c = a % b; a = b; b = c; } return a; }\n public static void main");
        var pairs = Fingerprints.similar(List.of(new Fingerprints.Print(1, "ana", Fingerprints.of(Language.JAVA, ORIGINAL)), new Fingerprints.Print(2, "ben", Fingerprints.of(Language.JAVA, wrapped))), 0.6);
        assertThat(pairs).singleElement().satisfies(p -> assertThat(p.similarity()).isGreaterThan(0.7));
    }

    @Test void whatEverybodyWritesProvesNothing() {
        List<Fingerprints.Print> prints = new ArrayList<>();
        for (int i = 0; i < 12; i++) prints.add(new Fingerprints.Print(i, "user" + i, Fingerprints.of(Language.JAVA, ORIGINAL)));
        assertThat(Fingerprints.similar(prints, 0.5)).isEmpty();
    }

    // ---------- runners, limits, tokens ----------
    @ParameterizedTest @CsvSource({"0,0,2,1,2", "100,2,2,2,12", "1000,2,1,2,52", "100000,2,5,2,200", "0,0,1,40,30", "0,20,1,20,20"})
    void theFleetFollowsTheWaitingTime(long queued, long running, double seconds, int current, int desired) {
        assertThat(new RunnerPlan(2, 200, 20).desired(queued, running, seconds, current)).isEqualTo(desired);
    }

    @Test void limitsPerLanguage() {
        assertThat(Language.JAVA.limits(700, 64)).isEqualTo(new Language.Limits(1900, 7700, 64, 1_000_000, 64));
        assertThat(Language.PYTHON.limits(700, 64).cpuMillis()).isEqualTo(2900);
    }

    @Test void aTokenCannotBeChangedAndEnds() {
        String secret = "0123456789abcdef0123456789abcdef";
        Tokens t = new Tokens(secret, Duration.ofHours(1), Clock.fixed(START, ZoneOffset.UTC));
        String token = t.issue("ana");
        assertThat(t.user(token)).contains("ana");
        assertThat(t.user(token.replaceFirst("^[^.]+", "YmVu"))).isEmpty();
        assertThat(t.user("")).isEmpty();
        assertThat(t.user("a.b.c")).isEmpty();
        assertThat(new Tokens(secret, Duration.ofHours(1), Clock.fixed(START.plusSeconds(3601), ZoneOffset.UTC)).user(token)).isEmpty();
        assertThatThrownBy(() -> new Tokens("short", Duration.ofHours(1), Clock.systemUTC())).isInstanceOf(IllegalStateException.class);
    }
}
