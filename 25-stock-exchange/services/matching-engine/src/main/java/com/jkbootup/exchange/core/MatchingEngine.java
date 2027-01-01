package com.jkbootup.exchange.core;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

import static com.jkbootup.exchange.core.Rules.*;

/**
 * The exchange as a state machine: the same commands in the same order always give the same events and the same state. That one property carries recovery,
 * the hot standby and every test here. It holds because this class has one thread, reads no clock, draws no random number, and never walks a
 * structure whose order depends on memory addresses.
 *
 * <p>Within one instrument a better price trades first, and at one price the older order trades first. A trade happens at the price of the order that waited.
 */
public final class MatchingEngine {
    private static final int NIL = OrderPool.NIL;

    private final Rules rules;
    private final OrderPool pool;
    private final BookSide[] bids, asks;
    private final Accounts accounts;
    private final LongLongMap slotOfOrder;
    private final DedupWindow dedup;
    private final int[] lastPrice, windowPrice;
    private final long[] windowStart;
    private final boolean[] halted;

    private long lastSeq, lastTs, nextEventSeq = 1, digest = 1;

    // The event that waits for its LAST flag, and the one being filled.
    private Event pending = new Event(), filling = new Event();
    private boolean hasPending;
    private Command command;
    private EventSink out;

    public MatchingEngine(Rules rules) {
        this.rules = rules;
        int n = rules.instruments().size();
        pool = new OrderPool(rules.maxOpenOrders());
        bids = new BookSide[n];
        asks = new BookSide[n];
        accounts = new Accounts(rules.maxAccounts(), n);
        slotOfOrder = new LongLongMap(rules.maxOpenOrders());
        dedup = new DedupWindow(rules.dedupWindow());
        lastPrice = new int[n];
        windowPrice = new int[n];
        windowStart = new long[n];
        halted = new boolean[n];
        for (int i = 0; i < n; i++) {
            bids[i] = new BookSide(pool, true);
            asks[i] = new BookSide(pool, false);
            lastPrice[i] = windowPrice[i] = rules.instruments().get(i).listingPrice();
        }
    }

    /** Applies one sequenced command. Every command gives at least one event, and the last one carries {@link Event#LAST}. */
    public void apply(Command c, EventSink sink) {
        if (c.seq != lastSeq + 1) throw new IllegalStateException("command " + c.seq + " after " + lastSeq);
        command = c;
        out = sink;
        lastSeq = c.seq;
        lastTs = c.ts;
        switch (c.type) {
            case Command.NEW -> newOrder(c);
            case Command.CANCEL -> cancel(c);
            case Command.REPLACE -> replace(c);
            case Command.DEPOSIT -> deposit(c);
            case Command.HALT, Command.RESUME -> haltOrResume(c);
            default -> reject(Reason.BAD_REQUEST);
        }
        finish();
    }

    // ---------------------------------------------------------------- new order

    private void newOrder(Command c) {
        byte bad = wellFormed(c);
        if (bad != Reason.NONE) { reject(bad); return; }
        long key = DedupWindow.key(c.account, c.clientOrderId);
        if (repeated(key)) return;

        int s = c.symbol;
        BookSide other = c.side == BUY ? asks[s] : bids[s];
        int band = Math.max(1, (int) ((long) lastPrice[s] * rules.bandPercent() / 100));
        int limit = c.kind == MARKET ? marketLimit(c.side, s, band) : c.price;

        byte why = Reason.NONE;
        if (halted[s]) why = Reason.HALTED;
        else if (c.side == BUY ? limit > lastPrice[s] + band : limit < lastPrice[s] - band) why = Reason.PRICE_BAND;
        else if ((long) limit * c.quantity > rules.maxNotional()) why = Reason.TOO_LARGE;
        else if (c.kind == POST_ONLY && other.reaches(other.best(), limit)) why = Reason.WOULD_CROSS;
        else if (c.kind == FOK && !canFill(other, s, limit, c.quantity, c.account)) why = Reason.CANNOT_FILL;
        else if (pool.full()) why = Reason.BOOK_FULL;
        else why = accounts.check(c.account, s, c.side, limit, c.quantity, 0);

        if (why != Reason.NONE) {
            dedup.remember(key, -why);
            reject(why);
            return;
        }
        dedup.remember(key, c.seq);
        accounts.reserve(c.account, s, c.side, limit, c.quantity);
        Event e = event(Event.ACCEPTED);
        e.orderId = c.seq;
        e.price = limit;
        e.quantity = c.quantity;
        e.remaining = c.quantity;

        match(c.seq, c.account, c.clientOrderId, s, c.side, limit, c.quantity, c.kind == LIMIT || c.kind == POST_ONLY);
    }

    private byte wellFormed(Command c) {
        if (c.symbol < 0 || c.symbol >= lastPrice.length) return Reason.UNKNOWN_SYMBOL;
        if (c.account <= 0 || c.account >= rules.maxAccounts() || c.clientOrderId == 0) return Reason.BAD_REQUEST;
        if (c.side != BUY && c.side != SELL || c.kind < LIMIT || c.kind > MARKET) return Reason.BAD_REQUEST;
        if (c.kind != MARKET && (c.price < 1 || c.price >= PriceBitmap.SIZE)) return Reason.BAD_REQUEST;
        if (c.quantity < 1) return Reason.BAD_REQUEST;
        return c.quantity > rules.maxQuantity() ? Reason.TOO_LARGE : Reason.NONE;
    }

    /** A market order is a limit order at the edge of the band: without an edge, one large order could empty the book at any price. */
    private int marketLimit(byte side, int s, int band) {
        return side == BUY ? Math.min(PriceBitmap.SIZE - 1, lastPrice[s] + band) : Math.max(1, lastPrice[s] - band);
    }

    /** Looks before it leaps: a fill-or-kill order must not trade a part first and find out afterwards. */
    private boolean canFill(BookSide other, int s, int limit, int quantity, int account) {
        long open = quantity;
        int from = command.ts - windowStart[s] >= rules.haltWindowNanos() ? lastPrice[s] : windowPrice[s];
        for (int p = other.best(); other.reaches(p, limit); p = other.after(p)) {
            if (tooFar(p, from)) return false;                          // the halt would cut it in two
            for (int maker = other.first(p); maker != NIL; maker = pool.next[maker]) {
                if (pool.account[maker] == account) return false;       // it would stop at its own order
                if ((open -= pool.open[maker]) <= 0) return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- matching

    /** Trades an incoming order whose money or shares are already reserved at {@code limit}; what stays open rests or is cancelled. */
    private void match(long id, int account, int clientOrderId, int s, byte side, int limit, int open, boolean mayRest) {
        BookSide other = side == BUY ? asks[s] : bids[s];
        byte stop = Reason.NONE;
        while (open > 0 && stop == Reason.NONE && other.reaches(other.best(), limit)) {
            int price = other.best();
            boolean touched = false;
            for (int maker = other.first(price); maker != NIL && open > 0; ) {
                if (pool.account[maker] == account) {                   // nobody may trade with themselves; the newer order gives way
                    stop = Reason.SELF_TRADE;
                    break;
                }
                int fill = Math.min(open, pool.open[maker]);
                int behind = pool.next[maker];
                open -= fill;
                if (side == BUY) accounts.settle(account, pool.account[maker], s, price, limit, fill);
                else accounts.settle(pool.account[maker], account, s, price, price, fill);
                other.reduce(maker, fill);
                touched = true;

                Event e = event(Event.TRADE);
                e.orderId = id;
                e.otherOrderId = pool.id[maker];
                e.account = account;
                e.otherAccount = pool.account[maker];
                e.price = price;
                e.quantity = fill;
                e.remaining = open;
                e.otherRemaining = pool.open[maker];
                e.side = side;
                e.clientOrderId = clientOrderId;

                if (pool.open[maker] == 0) forget(other, maker);
                if (movedTooFar(s, price)) {
                    stop = Reason.VOLATILITY;
                    break;
                }
                maker = behind;
            }
            if (touched) level(s, side == BUY ? SELL : BUY, other, price);
        }
        if (stop == Reason.VOLATILITY) {
            halted[s] = true;
            Event e = event(Event.HALTED);
            e.reason = Reason.VOLATILITY;
            e.price = lastPrice[s];
        }
        if (open == 0) return;
        if (mayRest && stop == Reason.NONE) {
            rest(id, account, clientOrderId, s, side, limit, open);
        } else {
            accounts.release(account, s, side, limit, open);
            canceled(id, account, clientOrderId, side, limit, open, stop == Reason.NONE ? Reason.NOT_FILLED : stop);
        }
    }

    private void rest(long id, int account, int clientOrderId, int s, byte side, int price, int open) {
        int slot = pool.take();
        pool.id[slot] = id;
        pool.account[slot] = account;
        pool.clientOrderId[slot] = clientOrderId;
        pool.price[slot] = price;
        pool.open[slot] = open;
        pool.symbol[slot] = (byte) s;
        pool.side[slot] = side;
        slotOfOrder.put(id, slot);
        BookSide own = side == BUY ? bids[s] : asks[s];
        own.append(slot);
        level(s, side, own, price);
    }

    private void forget(BookSide side, int slot) {
        side.remove(slot);
        slotOfOrder.remove(pool.id[slot]);
        pool.give(slot);
    }

    /** Remembers the trade price, and says whether trading must pause: too far from where the current window began. */
    private boolean movedTooFar(int s, int price) {
        if (command.ts - windowStart[s] >= rules.haltWindowNanos()) {
            windowStart[s] = command.ts;
            windowPrice[s] = lastPrice[s];
        }
        lastPrice[s] = price;
        return tooFar(price, windowPrice[s]);
    }

    private boolean tooFar(int price, int from) {
        return Math.abs((long) price - from) * 100 > (long) from * rules.haltPercent();
    }

    // ---------------------------------------------------------------- cancel and replace

    private int ownedSlot(Command c) {
        long slot = c.orderId > 0 ? slotOfOrder.get(c.orderId) : LongLongMap.MISSING;
        // An order of someone else is reported exactly like an order that does not exist.
        return slot == LongLongMap.MISSING || pool.account[(int) slot] != c.account ? NIL : (int) slot;
    }

    private void cancel(Command c) {
        int slot = ownedSlot(c);
        if (slot == NIL) { reject(Reason.UNKNOWN_ORDER); return; }
        takeOut(slot, true);
    }

    private void takeOut(int slot, boolean tell) {
        int s = pool.symbol[slot], price = pool.price[slot], open = pool.open[slot], account = pool.account[slot];
        byte side = pool.side[slot];
        BookSide own = side == BUY ? bids[s] : asks[s];
        accounts.release(account, s, side, price, open);
        if (tell) canceled(pool.id[slot], account, pool.clientOrderId[slot], side, price, open, Reason.BY_OWNER);
        forget(own, slot);
        level(s, side, own, price);
    }

    /**
     * Asking for less at the same price keeps the place in the queue, because nobody behind is hurt. A new price or a larger quantity goes to the back:
     * otherwise people would queue early with one share and grow later.
     */
    private void replace(Command c) {
        if (c.clientOrderId == 0 || c.account <= 0 || c.account >= rules.maxAccounts()
                || c.price < 1 || c.price >= PriceBitmap.SIZE || c.quantity < 1) { reject(Reason.BAD_REQUEST); return; }
        if (c.quantity > rules.maxQuantity()) { reject(Reason.TOO_LARGE); return; }
        long key = DedupWindow.key(c.account, c.clientOrderId);
        if (repeated(key)) return;
        int slot = ownedSlot(c);
        byte why = Reason.NONE;
        int s = 0;
        byte side = 0;
        if (slot == NIL) {
            why = Reason.UNKNOWN_ORDER;
        } else {
            s = pool.symbol[slot];
            side = pool.side[slot];
            command.symbol = s;                                         // the order knows its instrument better than the message
            int band = Math.max(1, (int) ((long) lastPrice[s] * rules.bandPercent() / 100));
            if (halted[s]) why = Reason.HALTED;
            else if (side == BUY ? c.price > lastPrice[s] + band : c.price < lastPrice[s] - band) why = Reason.PRICE_BAND;
            else if ((long) c.price * c.quantity > rules.maxNotional()) why = Reason.TOO_LARGE;
            else why = accounts.check(c.account, s, side, c.price, c.quantity, Accounts.holds(side, pool.price[slot], pool.open[slot]));
        }
        dedup.remember(key, why == Reason.NONE ? c.orderId : -why);
        if (why != Reason.NONE) { reject(why); return; }

        boolean keeps = c.price == pool.price[slot] && c.quantity <= pool.open[slot];
        Event e = event(Event.REPLACED);
        e.orderId = c.orderId;
        e.account = c.account;
        e.side = side;
        e.price = c.price;
        e.quantity = c.quantity;
        e.remaining = c.quantity;
        e.flags = keeps ? Event.KEPT_PRIORITY : 0;
        if (keeps) {
            int less = pool.open[slot] - c.quantity;
            BookSide own = side == BUY ? bids[s] : asks[s];
            accounts.release(c.account, s, side, c.price, less);
            own.reduce(slot, less);
            level(s, side, own, c.price);
        } else {
            int clientOrderId = pool.clientOrderId[slot];
            takeOut(slot, false);
            accounts.reserve(c.account, s, side, c.price, c.quantity);
            match(c.orderId, c.account, clientOrderId, s, side, c.price, c.quantity, true);
        }
    }

    // ---------------------------------------------------------------- administration

    private void deposit(Command c) {
        boolean cash = c.symbol == CASH;
        if (!cash && (c.symbol < 0 || c.symbol >= lastPrice.length)) { reject(Reason.UNKNOWN_SYMBOL); return; }
        if (c.account <= 0 || c.account >= rules.maxAccounts() || c.clientOrderId == 0 || c.amount <= 0 || c.amount > 1L << 50) {
            reject(Reason.BAD_REQUEST);
            return;
        }
        long key = DedupWindow.key(c.account, c.clientOrderId);
        if (repeated(key)) return;
        dedup.remember(key, c.seq);
        if (cash) accounts.cash[c.account] += c.amount;
        else accounts.shares[accounts.at(c.account, c.symbol)] += c.amount;
        event(Event.DEPOSITED).otherOrderId = c.amount;
    }

    private void haltOrResume(Command c) {
        if (c.symbol < 0 || c.symbol >= lastPrice.length) { reject(Reason.UNKNOWN_SYMBOL); return; }
        boolean halt = c.type == Command.HALT;
        halted[c.symbol] = halt;
        if (!halt) {                                                    // a fresh window, or the next trade would stop it again
            windowPrice[c.symbol] = lastPrice[c.symbol];
            windowStart[c.symbol] = c.ts;
        }
        event(halt ? Event.HALTED : Event.RESUMED).price = lastPrice[c.symbol];
    }

    // ---------------------------------------------------------------- events

    private boolean repeated(long key) {
        long outcome = dedup.find(key);
        if (outcome == LongLongMap.MISSING) return false;
        Event e = event(Event.REJECTED);
        e.flags = Event.REPEATED;
        if (outcome > 0) {
            e.reason = Reason.DUPLICATE;
            e.orderId = outcome;
        } else {
            e.reason = (byte) -outcome;
        }
        return true;
    }

    private void reject(byte reason) {
        Event e = event(Event.REJECTED);
        e.reason = reason;
        e.orderId = command.orderId;
        e.price = command.price;
        e.quantity = command.quantity;
    }

    private void canceled(long id, int account, int clientOrderId, byte side, int price, int open, byte reason) {
        Event e = event(Event.CANCELED);
        e.orderId = id;
        e.account = account;
        e.clientOrderId = clientOrderId;
        e.side = side;
        e.price = price;
        e.quantity = open;
        e.reason = reason;
    }

    private void level(int s, byte side, BookSide book, int price) {
        Event e = event(Event.LEVEL);
        e.account = 0;                                                  // public information carries no owner
        e.clientOrderId = 0;
        e.side = side;
        e.price = price;
        e.quantity = (int) Math.min(Integer.MAX_VALUE, book.total(price));
        e.remaining = book.count(price);
        e.symbol = s;
    }

    private Event event(byte type) {
        if (hasPending) emit((byte) 0);
        Event e = filling;
        filling = pending;
        pending = e;
        hasPending = true;
        e.clear();
        e.type = type;
        e.eventSeq = nextEventSeq++;
        e.commandSeq = command.seq;
        e.ts = command.ts;
        e.account = command.account;
        e.clientOrderId = command.clientOrderId;
        e.symbol = command.symbol;
        e.side = command.side;
        return e;
    }

    private void finish() {
        emit(Event.LAST);
        command = null;
        out = null;
    }

    private void emit(byte flag) {
        Event e = pending;
        e.flags |= flag;
        long h = Mix.of(digest, e.commandSeq);
        h = Mix.of(h, e.orderId);
        h = Mix.of(h, e.otherOrderId);
        h = Mix.of(h, (long) e.price << 32 | e.quantity);
        h = Mix.of(h, (long) e.remaining << 32 | (e.type & 0xFFL) << 24 | (e.reason & 0xFFL) << 16 | (e.side & 0xFFL) << 8 | e.flags & 0xFFL);
        digest = Mix.of(h, e.ts);
        hasPending = false;
        out.on(e);
    }

    // ---------------------------------------------------------------- questions

    public Rules rules() { return rules; }
    public long lastSeq() { return lastSeq; }
    public long lastTs() { return lastTs; }
    public long nextEventSeq() { return nextEventSeq; }
    /** A running hash over every event since the beginning: two nodes with the same value at the same command said exactly the same things. */
    public long digest() { return digest; }
    public int openOrders() { return pool.used(); }
    public int bestBid(int symbol) { return bids[symbol].best(); }
    public int bestAsk(int symbol) { return asks[symbol].best(); }
    public long quantityAt(int symbol, byte side, int price) { return (side == BUY ? bids : asks)[symbol].total(price); }
    public int lastPrice(int symbol) { return lastPrice[symbol]; }
    public boolean halted(int symbol) { return halted[symbol]; }
    public long cash(int account) { return accounts.cash[account]; }
    public long cashReserved(int account) { return accounts.cashReserved[account]; }
    public long shares(int account, int symbol) { return accounts.shares[accounts.at(account, symbol)]; }
    public long sharesReserved(int account, int symbol) { return accounts.sharesReserved[accounts.at(account, symbol)]; }

    // ---------------------------------------------------------------- snapshot

    /**
     * Writes the whole state in one fixed order: books by price and then by place in the queue, never by slot number. So two engines with the same meaning
     * write the same bytes, and a hash of these bytes compares states.
     */
    public void write(DataOutput o) throws IOException {
        o.writeLong(rules.fingerprint());
        o.writeLong(lastSeq);
        o.writeLong(lastTs);
        o.writeLong(nextEventSeq);
        o.writeLong(digest);
        for (int s = 0; s < lastPrice.length; s++) {
            o.writeInt(lastPrice[s]);
            o.writeInt(windowPrice[s]);
            o.writeLong(windowStart[s]);
            o.writeBoolean(halted[s]);
            write(o, bids[s]);
            write(o, asks[s]);
        }
        for (int a = 0; a < rules.maxAccounts(); a++) {
            boolean used = accounts.cash[a] != 0;
            for (int s = 0; s < lastPrice.length; s++) used |= accounts.shares[accounts.at(a, s)] != 0;
            if (!used) continue;
            o.writeInt(a);
            o.writeLong(accounts.cash[a]);
            for (int s = 0; s < lastPrice.length; s++) o.writeLong(accounts.shares[accounts.at(a, s)]);
        }
        o.writeInt(-1);
        o.writeInt(dedup.size());
        for (int i = 0; i < dedup.size(); i++) {
            long key = dedup.keyAt(i);
            o.writeLong(key);
            o.writeLong(dedup.find(key));
        }
    }

    private void write(DataOutput o, BookSide side) throws IOException {
        for (int p = side.best(); p != -1; p = side.after(p)) {
            for (int s = side.first(p); s != NIL; s = pool.next[s]) {
                o.writeLong(pool.id[s]);
                o.writeInt(pool.account[s]);
                o.writeInt(pool.clientOrderId[s]);
                o.writeInt(p);
                o.writeInt(pool.open[s]);
            }
        }
        o.writeLong(-1);
    }

    /** Builds an engine from {@link #write}. Reservations are not stored: they follow from the open orders. */
    public static MatchingEngine read(Rules rules, DataInput in) throws IOException {
        if (in.readLong() != rules.fingerprint()) throw new IOException("the snapshot was made under other rules");
        MatchingEngine m = new MatchingEngine(rules);
        m.lastSeq = in.readLong();
        m.lastTs = in.readLong();
        m.nextEventSeq = in.readLong();
        m.digest = in.readLong();
        for (int s = 0; s < m.lastPrice.length; s++) {
            m.lastPrice[s] = in.readInt();
            m.windowPrice[s] = in.readInt();
            m.windowStart[s] = in.readLong();
            m.halted[s] = in.readBoolean();
            m.readSide(in, s, BUY);
            m.readSide(in, s, SELL);
        }
        for (int a = in.readInt(); a != -1; a = in.readInt()) {
            m.accounts.cash[a] = in.readLong();
            for (int s = 0; s < m.lastPrice.length; s++) m.accounts.shares[m.accounts.at(a, s)] = in.readLong();
        }
        for (int i = in.readInt(); i > 0; i--) m.dedup.remember(in.readLong(), in.readLong());
        return m;
    }

    private void readSide(DataInput in, int s, byte side) throws IOException {
        for (long id = in.readLong(); id != -1; id = in.readLong()) {
            int slot = pool.take();
            pool.id[slot] = id;
            pool.account[slot] = in.readInt();
            pool.clientOrderId[slot] = in.readInt();
            pool.price[slot] = in.readInt();
            pool.open[slot] = in.readInt();
            pool.symbol[slot] = (byte) s;
            pool.side[slot] = side;
            slotOfOrder.put(id, slot);
            (side == BUY ? bids[s] : asks[s]).append(slot);
            accounts.reserve(pool.account[slot], s, side, pool.price[slot], pool.open[slot]);
        }
    }

    /** A hash of the whole state, for tests and for the admin page. It walks everything, so it is not for the hot path. */
    public long stateHash() {
        long[] h = {1};
        try {
            write(new java.io.DataOutputStream(new java.io.OutputStream() {
                @Override public void write(int b) { h[0] = Mix.of(h[0], b & 0xFF); }
            }));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return h[0];
    }
}
