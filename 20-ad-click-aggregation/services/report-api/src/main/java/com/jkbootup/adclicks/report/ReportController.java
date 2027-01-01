package com.jkbootup.adclicks.report;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
class ReportController {
    record Series(String adId, Instant finalUpTo, List<Counts.Point> points) {}

    record Bill(String adId, Instant from, Instant to, long clicks, long spendMicros) {}

    record Rejections(String adId, long clicks, List<Counts.Reason> reasons) {}

    record Freshness(Instant finalUpTo, Double secondsBehind, List<Counts.PartitionState> partitions) {}

    private final Counts counts;
    private final Clock clock;

    ReportController(Counts counts, Clock clock) {
        this.counts = counts;
        this.clock = clock;
    }

    /** Counts are shown from the first second on; {@code isFinal} says which of them can still grow. */
    @GetMapping("/ads/{adId}/clicks")
    Series clicks(Caller caller, @PathVariable String adId, @RequestParam Instant from, @RequestParam Instant to, @RequestParam(defaultValue = "minute") String step) {
        check(caller, adId);
        var finalUpTo = counts.finalUpTo();
        return new Series(adId, finalUpTo.orElse(null), counts.series(adId, Range.of(from, to, step), finalUpTo));
    }

    /** Money is not guessed: before the last minute of the range is final there is no bill. */
    @GetMapping("/ads/{adId}/bill")
    Bill bill(Caller caller, @PathVariable String adId, @RequestParam Instant from, @RequestParam Instant to) {
        check(caller, adId);
        Range range = Range.of(from, to, Duration.between(from, to).toDays() > 1 ? "hour" : "minute");
        Instant finalUpTo = counts.finalUpTo().orElse(Instant.EPOCH);
        if (range.to().isAfter(finalUpTo)) throw new Problems.NotFinal(finalUpTo);
        Counts.Total t = counts.total(adId, from, to);
        return new Bill(adId, from, to, t.clicks(), t.spendMicros());
    }

    @GetMapping("/ads/{adId}/rejections")
    Rejections rejections(Caller caller, @PathVariable String adId, @RequestParam Instant from, @RequestParam Instant to) {
        check(caller, adId);
        Range.of(from, to, "minute");
        List<Counts.Reason> reasons = counts.rejections(adId, from, to);
        return new Rejections(adId, reasons.stream().mapToLong(Counts.Reason::clicks).sum(), reasons);
    }

    @GetMapping("/top")
    List<Counts.AdTotal> top(Caller caller, @RequestParam Instant from, @RequestParam Instant to, @RequestParam(defaultValue = "10") int limit) {
        Range.of(from, to, "minute");
        return counts.top(caller, from, to, between(limit));
    }

    @GetMapping("/freshness")
    Freshness freshness(Caller caller) {
        Instant upTo = counts.finalUpTo().orElse(null);
        Double behind = upTo == null ? null : Duration.between(upTo, clock.instant()).toMillis() / 1000.0;
        return new Freshness(upTo, behind, caller.isOperator() ? counts.partitions() : List.of());
    }

    @GetMapping("/replays")
    List<Counts.Run> replays(Caller caller, @RequestParam(defaultValue = "20") int limit) {
        onlyOperators(caller);
        return counts.runs(between(limit));
    }

    @GetMapping("/replays/{runId}/differences")
    List<Counts.Difference> differences(Caller caller, @PathVariable long runId, @RequestParam(defaultValue = "100") int limit) {
        onlyOperators(caller);
        return counts.differences(runId, between(limit));
    }

    /** The same answer for an ad that does not exist and for one of somebody else: a 403 would confirm that it exists. */
    private static void check(Caller caller, String adId) {
        if (!caller.maySee(adId)) throw new Problems.NotFound();
    }

    private static void onlyOperators(Caller caller) {
        if (!caller.isOperator()) throw new Problems.NotFound();
    }

    private static int between(int limit) {
        if (limit < 1 || limit > 1_000) throw new Problems.BadRequest("limit is 1 to 1000");
        return limit;
    }
}
