package com.jkbootup.adclicks.aggregator.core;

import java.util.Locale;

/**
 * Decides whether a click is billed. The live stream and the replay use this same class: if they had two versions of the rules, every
 * difference between them would look like lost clicks.
 *
 * <p>All memory (ids, counts per minute) depends only on the records of the last {@link Rules#memoryMs()} of the log.
 */
public final class Adjudicator {
    private static final String[] CRAWLERS = {"bot", "crawler", "spider", "headless", "curl/", "python-"};

    private final Rules rules;
    private final SeenClicks seen;
    private final MinuteCap perDevice, perAddress;

    public Adjudicator(Rules rules) {
        this(rules, SeenClicks.SLACK_MINUTES + 1);
    }

    private Adjudicator(Rules rules, int capMinutes) {
        this.rules = rules;
        seen = new SeenClicks(rules.duplicateHorizonMin());
        perDevice = new MinuteCap(capMinutes);
        perAddress = new MinuteCap(capMinutes);
    }

    /**
     * For a replay, which reads one partition after the other: time jumps back at the start of each partition, so nothing may be
     * forgotten in between, and a duplicate is a duplicate whatever the distance.
     */
    public static Adjudicator remembersEverything(Rules rules) {
        int always = 60 * 24 * 365;
        return new Adjudicator(new Rules(rules.impressionTtlMs(), rules.fastestHumanMs(), rules.clicksPerDevice(), rules.clicksPerAddress(), always), always);
    }

    public Verdict judge(Click c) {
        long received = c.receivedAt(), ad = Hash64.of(c.adId());
        if (!seen.add(Hash64.of(c.clickId()), received)) return Verdict.DUPLICATE;

        // Counted before any rule returns: the counts must not depend on which rule rejected the click.
        int byDevice = perDevice.increment(Hash64.mix(ad ^ Hash64.of(c.device())), received);
        int byAddress = perAddress.increment(Hash64.mix(ad ^ Hash64.of(c.ip())), received);

        long afterImpression = c.eventTime() - c.issuedAt();
        if (isCrawler(c.agent())) return Verdict.BOT_AGENT;
        if (afterImpression > rules.impressionTtlMs()) return Verdict.STALE_IMPRESSION;
        if (afterImpression < rules.fastestHumanMs()) return Verdict.TOO_FAST;
        if (byDevice > rules.clicksPerDevice()) return Verdict.REPEAT_CLICKER;
        if (byAddress > rules.clicksPerAddress()) return Verdict.BUSY_ADDRESS;
        return Verdict.VALID;
    }

    public long remembered() {
        return seen.size();
    }

    private static boolean isCrawler(String agent) {
        String a = agent.toLowerCase(Locale.ROOT);
        for (String word : CRAWLERS) if (a.contains(word)) return true;
        return false;
    }
}
