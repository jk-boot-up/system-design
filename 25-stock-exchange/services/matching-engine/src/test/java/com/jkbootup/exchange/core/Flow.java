package com.jkbootup.exchange.core;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

import static com.jkbootup.exchange.core.Rules.*;

/** A repeatable stream of commands from a seed: deposits first, then a mixture that trades, cancels, changes, repeats itself and makes mistakes. */
public final class Flow {
    public static final int ACCOUNTS = 12;
    public static final Rules SMALL = new Rules(List.of(new Instrument("QFTHR", "Quillfeather Paper", 1_000), new Instrument("MSGTE", "Mossgate Power", 500)),
            64, 4096, 512, 10_000, 100_000_000L, 10, 20, 1_000_000_000L);

    private final SplittableRandom random;
    private final Rules rules;
    private final List<long[]> known = new ArrayList<>();
    private long seq, ts = 1_700_000_000_000_000_000L;
    private int client;

    public Flow(long seed, Rules rules) {
        random = new SplittableRandom(seed);
        this.rules = rules;
    }

    public Command next(int accounts) {
        int n = rules.instruments().size();
        Command c;
        int funding = accounts * (n + 1);
        if (seq < funding) {
            int account = (int) (seq / (n + 1)) + 1, what = (int) (seq % (n + 1)) - 1;
            c = Command.deposit(account, -(int) seq - 1, what, what == CASH ? 2_000_000 : 1_000);
        } else {
            int account = random.nextInt(1, accounts + 1), symbol = random.nextInt(n), dice = random.nextInt(100);
            if (dice < 60 || known.isEmpty()) {
                int listing = rules.instruments().get(symbol).listingPrice();
                byte kind = dice < 40 ? LIMIT : (byte) random.nextInt(LIMIT, MARKET + 1);
                c = Command.order(account, dice == 0 && client > 5 ? client - random.nextInt(5) : ++client, symbol, random.nextBoolean() ? BUY : SELL, kind,
                        listing + random.nextInt(-listing / 12, listing / 12 + 1), random.nextInt(1, 120));
            } else if (dice < 85) {
                long[] o = known.get(Math.max(0, known.size() - 1 - random.nextInt(Math.min(400, known.size()))));
                c = Command.cancel(dice == 60 ? account : (int) o[1], symbol, o[0]);
            } else if (dice < 98) {
                long[] o = known.get(Math.max(0, known.size() - 1 - random.nextInt(Math.min(200, known.size()))));
                int listing = rules.instruments().get((int) o[2]).listingPrice();
                c = Command.replace((int) o[1], ++client, symbol, o[0], random.nextBoolean() ? (int) o[3] : listing + random.nextInt(-listing / 15, listing / 15 + 1), random.nextInt(1, 120));
            } else {
                c = Command.admin(dice == 98 && random.nextInt(20) == 0 ? Command.HALT : Command.RESUME, symbol);
            }
        }
        c.seq = ++seq;
        c.ts = ts += random.nextInt(1, 2_000_000);
        if (c.type == Command.NEW) known.add(new long[]{c.seq, c.account, c.symbol, c.price});
        return c;
    }
}
