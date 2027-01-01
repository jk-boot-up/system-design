package com.jkbootup.leaderboard.core;

import java.time.Duration;
import java.util.Optional;

/**
 * The cheapest check against made-up scores: nobody earns points faster than the game gives them out. The duration is measured by the server between
 * handing out the run and receiving the score, so a client cannot lie about it, only wait.
 *
 * @param startBonus      points a run may have after no time at all
 * @param pointsPerSecond the fastest anybody can earn
 */
public record ScoreRule(long startBonus, long pointsPerSecond) {
    /** @return why the score cannot be true, or empty when it can */
    public Optional<String> objection(long score, Duration played) {
        long most = startBonus + pointsPerSecond * Math.max(0, played.toMillis()) / 1000;
        return score <= most ? Optional.empty()
                : Optional.of("%d points in %d ms; at most %d are possible".formatted(score, played.toMillis(), most));
    }
}
