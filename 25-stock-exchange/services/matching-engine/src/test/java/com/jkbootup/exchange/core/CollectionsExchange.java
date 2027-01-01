package com.jkbootup.exchange.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.jkbootup.exchange.core.Rules.*;

/**
 * The same exchange once more, the way one would write it on the first day: TreeMap, LinkedHashMap, objects. It is slow and easy to believe. Random commands
 * go to both, and every event must be the same. It is also the yardstick of the benchmark.
 */
public final class CollectionsExchange {
    static final class Order {
        long id; int account, client, symbol, price, open; byte side;
    }

    private final Rules rules;
    private final List<TreeMap<Integer, LinkedHashMap<Long, Order>>> bids = new ArrayList<>(), asks = new ArrayList<>();
    private final Map<Long, Order> orders = new HashMap<>();
    private final Map<Integer, Long> cash = new HashMap<>(), cashHeld = new HashMap<>();
    private final Map<List<Integer>, Long> shares = new HashMap<>(), sharesHeld = new HashMap<>();
    private final LinkedHashMap<List<Integer>, Long> seen = new LinkedHashMap<>();
    private final int[] last, windowPrice;
    private final long[] windowStart;
    private final boolean[] halted;
    private List<String> out;
    private Command c;

    public CollectionsExchange(Rules rules) {
        this.rules = rules;
        int n = rules.instruments().size();
        last = new int[n];
        windowPrice = new int[n];
        windowStart = new long[n];
        halted = new boolean[n];
        for (int i = 0; i < n; i++) {
            bids.add(new TreeMap<>(java.util.Comparator.reverseOrder()));
            asks.add(new TreeMap<>());
            last[i] = windowPrice[i] = rules.instruments().get(i).listingPrice();
        }
    }

    static String text(Event e) {
        return e.toString() + " acct " + e.account + "/" + e.otherAccount + " left " + e.remaining + "/" + e.otherRemaining + " client " + e.clientOrderId + " sym " + e.symbol + " side " + e.side;
    }

    private void tell(byte type, java.util.function.Consumer<Event> fill) {
        if (out == null) return;
        Event e = new Event();
        e.type = type; e.account = c.account; e.clientOrderId = c.clientOrderId; e.symbol = c.symbol; e.side = c.side;
        fill.accept(e);
        out.add(text(e));
    }

    private void refuse(int why) {
        tell(Event.REJECTED, e -> { e.reason = (byte) why; e.orderId = c.orderId; });
    }

    /** @param events receives what happened, or null when nobody wants to know */
    public void apply(Command command, List<String> events) {
        c = command;
        out = events;
        switch (c.type) {
            case Command.NEW -> add();
            case Command.CANCEL -> {
                Order o = orders.get(c.orderId);
                if (o == null || o.account != c.account) { refuse(Reason.UNKNOWN_ORDER); return; }
                takeOut(o, true);
            }
            case Command.REPLACE -> change();
            case Command.DEPOSIT -> {
                List<Integer> key = List.of(c.account, c.clientOrderId);
                if (repeated(key)) return;
                remember(key, c.seq);
                if (c.symbol == CASH) cash.merge(c.account, c.amount, Long::sum); else shares.merge(List.of(c.account, c.symbol), c.amount, Long::sum);
                tell(Event.DEPOSITED, e -> e.otherOrderId = c.amount);
            }
            default -> {
                halted[c.symbol] = c.type == Command.HALT;
                if (!halted[c.symbol]) { windowPrice[c.symbol] = last[c.symbol]; windowStart[c.symbol] = c.ts; }
                tell(halted[c.symbol] ? Event.HALTED : Event.RESUMED, e -> e.price = last[c.symbol]);
            }
        }
    }

    private boolean repeated(List<Integer> key) {
        Long outcome = seen.get(key);
        if (outcome == null) return false;
        tell(Event.REJECTED, e -> {
            e.flags = Event.REPEATED;
            e.reason = outcome > 0 ? Reason.DUPLICATE : (byte) -outcome;
            e.orderId = Math.max(0, outcome);
        });
        return true;
    }

    private void remember(List<Integer> key, long outcome) {
        seen.put(key, outcome);
        if (seen.size() > rules.dedupWindow()) seen.remove(seen.keySet().iterator().next());
    }

    private long free(byte side, int account, int symbol) {
        return side == BUY ? cash.getOrDefault(account, 0L) - cashHeld.getOrDefault(account, 0L)
                : shares.getOrDefault(List.of(account, symbol), 0L) - sharesHeld.getOrDefault(List.of(account, symbol), 0L);
    }

    private void hold(byte side, int account, int symbol, int price, long quantity) {
        if (side == BUY) cashHeld.merge(account, price * quantity, Long::sum);
        else sharesHeld.merge(List.of(account, symbol), quantity, Long::sum);
    }

    private static boolean crosses(byte side, int limit, int price) {
        return side == BUY ? price <= limit : price >= limit;
    }

    private void add() {
        if (c.quantity < 1 || c.side != BUY && c.side != SELL || c.kind != MARKET && c.price < 1) { refuse(Reason.BAD_REQUEST); return; }
        if (c.quantity > rules.maxQuantity()) { refuse(Reason.TOO_LARGE); return; }
        List<Integer> key = List.of(c.account, c.clientOrderId);
        if (repeated(key)) return;
        int s = c.symbol, band = Math.max(1, last[s] * rules.bandPercent() / 100);
        int limit = c.kind != MARKET ? c.price : c.side == BUY ? last[s] + band : Math.max(1, last[s] - band);
        var other = c.side == BUY ? asks.get(s) : bids.get(s);
        int why = Reason.NONE;
        if (halted[s]) why = Reason.HALTED;
        else if (c.side == BUY ? limit > last[s] + band : limit < last[s] - band) why = Reason.PRICE_BAND;
        else if ((long) limit * c.quantity > rules.maxNotional()) why = Reason.TOO_LARGE;
        else if (c.kind == POST_ONLY && !other.isEmpty() && crosses(c.side, limit, other.firstKey())) why = Reason.WOULD_CROSS;
        else if (c.kind == FOK && !fillable(other, s, limit)) why = Reason.CANNOT_FILL;
        else if (orders.size() >= rules.maxOpenOrders()) why = Reason.BOOK_FULL;
        else if (free(c.side, c.account, s) < (c.side == BUY ? (long) limit * c.quantity : c.quantity)) why = c.side == BUY ? Reason.INSUFFICIENT_FUNDS : Reason.INSUFFICIENT_SHARES;
        remember(key, why == 0 ? c.seq : -why);
        if (why != 0) { refuse(why); return; }
        hold(c.side, c.account, s, limit, c.quantity);
        tell(Event.ACCEPTED, e -> { e.orderId = c.seq; e.price = limit; e.quantity = e.remaining = c.quantity; });
        Order o = new Order();
        o.id = c.seq; o.account = c.account; o.client = c.clientOrderId; o.symbol = s; o.price = limit; o.open = c.quantity; o.side = c.side;
        run(o, c.kind == LIMIT || c.kind == POST_ONLY);
    }

    private boolean tooFar(int price, int from) {
        return Math.abs(price - from) * 100L > (long) from * rules.haltPercent();
    }

    private boolean fillable(TreeMap<Integer, LinkedHashMap<Long, Order>> other, int s, int limit) {
        int from = c.ts - windowStart[s] >= rules.haltWindowNanos() ? last[s] : windowPrice[s], need = c.quantity;
        for (var level : other.entrySet()) {
            if (!crosses(c.side, limit, level.getKey()) || tooFar(level.getKey(), from)) return false;
            for (Order m : level.getValue().values()) {
                if (m.account == c.account) return false;
                if ((need -= m.open) <= 0) return true;
            }
        }
        return false;
    }

    private void run(Order o, boolean mayRest) {
        int s = o.symbol;
        byte stop = 0, makerSide = o.side == BUY ? SELL : BUY;
        var other = o.side == BUY ? asks.get(s) : bids.get(s);
        while (o.open > 0 && stop == 0 && !other.isEmpty() && crosses(o.side, o.price, other.firstKey())) {
            int price = other.firstKey();
            var queue = other.firstEntry().getValue();
            boolean touched = false;
            while (o.open > 0 && !queue.isEmpty()) {
                Order m = queue.firstEntry().getValue();
                if (m.account == o.account) { stop = Reason.SELF_TRADE; break; }
                int fill = Math.min(o.open, m.open);
                o.open -= fill;
                m.open -= fill;
                touched = true;
                Order buy = o.side == BUY ? o : m, sell = buy == o ? m : o;
                hold(BUY, buy.account, s, buy.price, -fill);
                hold(SELL, sell.account, s, 0, -fill);
                cash.merge(buy.account, (long) -price * fill, Long::sum);
                cash.merge(sell.account, (long) price * fill, Long::sum);
                shares.merge(List.of(buy.account, s), (long) fill, Long::sum);
                shares.merge(List.of(sell.account, s), (long) -fill, Long::sum);
                tell(Event.TRADE, e -> {
                    e.orderId = o.id; e.otherOrderId = m.id; e.account = o.account; e.otherAccount = m.account; e.price = price; e.quantity = fill;
                    e.remaining = o.open; e.otherRemaining = m.open; e.side = o.side; e.clientOrderId = o.client;
                });
                if (m.open == 0) { queue.remove(m.id); orders.remove(m.id); }
                if (c.ts - windowStart[s] >= rules.haltWindowNanos()) { windowStart[s] = c.ts; windowPrice[s] = last[s]; }
                last[s] = price;
                if (tooFar(price, windowPrice[s])) { stop = Reason.VOLATILITY; break; }
            }
            if (touched) level(s, makerSide, price, queue);
            if (queue.isEmpty()) other.remove(price);
        }
        if (stop == Reason.VOLATILITY) {
            halted[s] = true;
            tell(Event.HALTED, e -> { e.reason = Reason.VOLATILITY; e.price = last[s]; });
        }
        if (o.open == 0) return;
        if (mayRest && stop == 0) {
            var queue = (o.side == BUY ? bids : asks).get(s).computeIfAbsent(o.price, p -> new LinkedHashMap<>());
            queue.put(o.id, o);
            orders.put(o.id, o);
            level(s, o.side, o.price, queue);
        } else {
            hold(o.side, o.account, s, o.price, -o.open);
            byte why = stop == 0 ? Reason.NOT_FILLED : stop;
            tell(Event.CANCELED, e -> { e.orderId = o.id; e.clientOrderId = o.client; e.side = o.side; e.price = o.price; e.quantity = o.open; e.reason = why; });
        }
    }

    private void level(int s, byte side, int price, LinkedHashMap<Long, Order> queue) {
        if (out == null) return;
        int total = queue.values().stream().mapToInt(o -> o.open).sum();
        tell(Event.LEVEL, e -> { e.account = 0; e.clientOrderId = 0; e.side = side; e.symbol = s; e.price = price; e.quantity = total; e.remaining = queue.size(); });
    }

    private void takeOut(Order o, boolean tell) {
        hold(o.side, o.account, o.symbol, o.price, -o.open);
        if (tell) tell(Event.CANCELED, e -> { e.orderId = o.id; e.clientOrderId = o.client; e.side = o.side; e.price = o.price; e.quantity = o.open; e.reason = Reason.BY_OWNER; });
        var book = (o.side == BUY ? bids : asks).get(o.symbol);
        var queue = book.get(o.price);
        queue.remove(o.id);
        orders.remove(o.id);
        if (queue.isEmpty()) book.remove(o.price);
        level(o.symbol, o.side, o.price, queue);
    }

    private void change() {
        if (c.price < 1 || c.quantity < 1) { refuse(Reason.BAD_REQUEST); return; }
        List<Integer> key = List.of(c.account, c.clientOrderId);
        if (repeated(key)) return;
        Order o = orders.get(c.orderId);
        int why = Reason.NONE;
        if (o == null || o.account != c.account) {
            why = Reason.UNKNOWN_ORDER;
        } else {
            c.symbol = o.symbol;
            int band = Math.max(1, last[o.symbol] * rules.bandPercent() / 100);
            long back = o.side == BUY ? (long) o.price * o.open : o.open;
            if (halted[o.symbol]) why = Reason.HALTED;
            else if (o.side == BUY ? c.price > last[o.symbol] + band : c.price < last[o.symbol] - band) why = Reason.PRICE_BAND;
            else if ((long) c.price * c.quantity > rules.maxNotional()) why = Reason.TOO_LARGE;
            else if (free(o.side, o.account, o.symbol) + back < (o.side == BUY ? (long) c.price * c.quantity : c.quantity)) why = o.side == BUY ? Reason.INSUFFICIENT_FUNDS : Reason.INSUFFICIENT_SHARES;
        }
        remember(key, why == 0 ? c.orderId : -why);
        if (why != 0) { refuse(why); return; }
        boolean keeps = c.price == o.price && c.quantity <= o.open;
        tell(Event.REPLACED, e -> { e.orderId = o.id; e.side = o.side; e.price = c.price; e.quantity = e.remaining = c.quantity; e.flags = keeps ? Event.KEPT_PRIORITY : 0; });
        if (keeps) {
            hold(o.side, o.account, o.symbol, o.price, c.quantity - o.open);
            o.open = c.quantity;
            level(o.symbol, o.side, o.price, (o.side == BUY ? bids : asks).get(o.symbol).get(o.price));
        } else {
            takeOut(o, false);
            o.price = c.price;
            o.open = c.quantity;
            hold(o.side, o.account, o.symbol, o.price, o.open);
            run(o, true);
        }
    }

    long cash(int account) { return cash.getOrDefault(account, 0L); }
    long cashHeld(int account) { return cashHeld.getOrDefault(account, 0L); }
    long shares(int account, int symbol) { return shares.getOrDefault(List.of(account, symbol), 0L); }
}
