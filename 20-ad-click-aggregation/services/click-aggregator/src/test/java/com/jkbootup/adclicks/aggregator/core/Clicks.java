package com.jkbootup.adclicks.aggregator.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Makes clicks for tests. */
public final class Clicks {
    /** 2026-01-31T10:00:00Z: the start of a minute, so that window borders are easy to read in the tests. */
    public static final long T0 = 1_769_853_600_000L;
    public static final String PHONE = "Mozilla/5.0 (Linux; Android 16)";

    private Clicks() {}

    /** An ordinary click: shown five seconds before, received at once, half a dollar. */
    public static Click at(String id, String ad, String device, long time) {
        return new Click(id, ad, device, "ip-" + device, PHONE, time - 5_000, time, time, 500_000);
    }

    public static Click received(Click c, long receivedAt) {
        return new Click(c.clickId(), c.adId(), c.device(), c.ip(), c.agent(), c.issuedAt(), c.clickedAt(), receivedAt, c.priceMicros());
    }

    /** A mixed log in the order of receipt: retries, late uploads, crawlers and busy devices among ordinary clicks. */
    public static List<Click> mixedLog(long seed, int size, double lateShare) {
        Random random = new Random(seed);
        List<Click> log = new ArrayList<>();
        long now = T0;
        for (int i = 0; i < size; i++) {
            now += random.nextInt(60);
            double kind = random.nextDouble();
            if (kind < 0.08 && !log.isEmpty()) {                       // the same click again, a little later
                log.add(received(log.get(log.size() - 1 - random.nextInt(Math.min(500, log.size()))), now));
                continue;
            }
            String ad = "acme.ad-" + (int) (20 * random.nextDouble() * random.nextDouble());
            String device = kind < 0.12 ? "busy" : "d" + random.nextInt(5_000);
            long happened = kind > 1 - lateShare ? now - 90_000 - random.nextInt(120_000) : now - random.nextInt(3_000);
            String agent = kind > 0.12 && kind < 0.14 ? "ExampleBot/1.0" : PHONE;
            log.add(new Click("c" + i, ad, device, "ip" + random.nextInt(800), agent, happened - 2_000 - random.nextInt(60_000), happened, now,
                    100_000 + random.nextInt(900_000)));
        }
        return log;
    }
}
