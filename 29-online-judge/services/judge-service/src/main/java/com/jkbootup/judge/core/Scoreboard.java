package com.jkbootup.judge.core;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Contest ranking: more problems solved first, then less penalty time. The penalty of a solved problem is the minute of the accepted submission plus a fixed
 * charge for every wrong one sent before it. The order of sending counts, not the order in which the runners finished.
 */
public final class Scoreboard {
    /** @param verdict null while it is being judged */
    public record Attempt(long id, Instant submittedAt, Verdict verdict) { }
    public record Cell(int wrong, Integer solvedMinute, int pending) {
        public boolean solved() { return solvedMinute != null; }
        int penalty(int perWrong) { return solved() ? solvedMinute + wrong * perWrong : 0; }
    }
    public record Row(int rank, String user, int solved, int penalty, Map<String, Cell> cells) { }

    private Scoreboard() { }

    /** @param hiddenFrom submissions from this moment on are shown as pending, whatever their verdict is */
    public static Cell cell(List<Attempt> attempts, Instant start, Instant hiddenFrom) {
        int wrong = 0, pending = 0;
        for (Attempt a : attempts.stream().sorted(Comparator.comparing(Attempt::submittedAt).thenComparingLong(Attempt::id)).toList()) {
            boolean hidden = hiddenFrom != null && !a.submittedAt().isBefore(hiddenFrom);
            if (a.verdict() == null || hidden) pending++;
            else if (a.verdict() == Verdict.ACCEPTED) {
                return new Cell(wrong, (int) Duration.between(start, a.submittedAt()).toMinutes(), 0);     // what came later does not count
            } else if (a.verdict().costsPenalty()) wrong++;
        }
        return new Cell(wrong, null, pending);
    }

    /** Equal results share a rank, and the next one skips places: 1, 2, 2, 4. */
    public static List<Row> rank(Map<String, Map<String, Cell>> cellsByUser, int penaltyPerWrong) {
        List<Row> rows = new ArrayList<>();
        cellsByUser.forEach((user, cells) -> rows.add(new Row(0, user, (int) cells.values().stream().filter(Cell::solved).count(),
                cells.values().stream().mapToInt(c -> c.penalty(penaltyPerWrong)).sum(), new TreeMap<>(cells))));
        rows.sort(Comparator.comparingInt(Row::solved).reversed().thenComparingInt(Row::penalty).thenComparing(Row::user));
        List<Row> ranked = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i), before = i == 0 ? null : ranked.get(i - 1);
            int rank = before != null && before.solved() == r.solved() && before.penalty() == r.penalty() ? before.rank() : i + 1;
            ranked.add(new Row(rank, r.user(), r.solved(), r.penalty(), r.cells()));
        }
        return ranked;
    }
}
