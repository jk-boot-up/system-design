package com.jkbootup.judge.service;

import com.jkbootup.judge.core.Fingerprints;
import com.jkbootup.judge.core.Fingerprints.Pair;
import com.jkbootup.judge.core.Scoreboard;
import com.jkbootup.judge.core.Scoreboard.Row;
import com.jkbootup.judge.store.JudgeStore;
import com.jkbootup.judge.store.Rows.Contest;
import com.jkbootup.judge.store.Rows.ProblemRow;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ContestService {
    public record Board(Contest contest, boolean frozen, List<String> problems, List<Row> rows) { }
    private record Kept(Board board, long madeAt) { }

    private static final long KEEP_NANOS = 1_000_000_000L;
    private final JudgeStore store;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Map<Long, Kept> kept = new ConcurrentHashMap<>();

    public ContestService(JudgeStore store, TransactionTemplate tx, Clock clock) {
        this.store = store;
        this.tx = tx;
        this.clock = clock;
    }

    public long create(String name, Instant start, Instant end, Instant freeze, int penaltyMinutes, List<String> slugs) {
        if (!start.isBefore(end) || freeze.isBefore(start) || freeze.isAfter(end)) throw new Problem(400, "invalid-times", "The freeze lies between the start and the end.");
        List<ProblemRow> problems = slugs.stream().map(s -> store.problem(s).orElseThrow(() -> Problem.notFound("The problem " + s))).toList();
        return tx.execute(t -> {
            long id = store.addContest(name, start, end, freeze, penaltyMinutes);
            for (int i = 0; i < problems.size(); i++) store.addContestProblem(id, String.valueOf((char) ('A' + i)), problems.get(i).id());
            return id;
        });
    }

    public void register(long id, String user) {
        if (!clock.instant().isBefore(contest(id).endsAt())) throw new Problem(409, "contest-closed", "The contest is over.");
        store.join(id, user);
    }

    public void reveal(long id) {
        if (clock.instant().isBefore(contest(id).endsAt())) throw new Problem(409, "contest-running", "The final board is shown after the end.");
        store.reveal(id);
        kept.remove(id);
    }

    /**
     * The board that everybody sees is computed once a second at most, by one thread, however many people look: "compute" locks this contest's entry, so the others wait for that
     * one answer. Administrators see the real standing, straight from the store.
     */
    public Board board(long id, boolean real) {
        if (real) return make(id, true);
        return kept.compute(id, (k, old) -> old != null && System.nanoTime() - old.madeAt() < KEEP_NANOS ? old : new Kept(make(id, false), System.nanoTime())).board();
    }

    private Board make(long id, boolean real) {
        Contest c = contest(id);
        boolean showAll = real || c.revealed();
        return new Board(c, !showAll && !clock.instant().isBefore(c.freezeAt()), List.copyOf(store.labels(id).values()), Scoreboard.rank(store.cells(id, showAll), c.penaltyMinutes()));
    }

    public Map<String, List<Pair>> similar(long id, double threshold) {
        Map<Long, String> labels = store.labels(contest(id).id());
        Map<String, List<Pair>> found = new LinkedHashMap<>();
        var prints = store.fingerprints(id);
        labels.forEach((problem, label) -> found.put(label, Fingerprints.similar(prints.getOrDefault(problem, new ArrayList<>()), threshold)));
        return found;
    }

    public Contest contest(long id) { return store.contest(id).orElseThrow(() -> Problem.notFound("The contest")); }
}
