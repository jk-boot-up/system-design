package com.jkbootup.payment.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One business fact written down as lines that add up to zero. A Journal that does not balance cannot be constructed, so no code path can
 * store one; the database checks the same rule again at commit.
 *
 * @param sourceKey names the fact ("capture:&lt;operation id&gt;"). It is unique in the database: the same fact is never booked twice.
 */
public record Journal(String sourceKey, Kind kind, UUID paymentId, List<Line> lines) {
    public enum Kind { CAPTURE, REFUND, SETTLEMENT, PAYOUT, ADJUSTMENT }
    public record Line(Account account, long amount) {}

    public Journal {
        lines = List.copyOf(lines);
        if (lines.size() < 2) throw new IllegalArgumentException("a journal needs at least two lines");
        Map<String, Long> sums = new HashMap<>();
        for (Line l : lines) {
            if (l.amount() == 0) throw new IllegalArgumentException("a line of zero says nothing");
            sums.merge(l.account().currency(), l.amount(), Math::addExact);
        }
        sums.forEach((currency, sum) -> { if (sum != 0) throw new IllegalArgumentException(kind + " is off by " + sum + " " + currency); });
    }

    public static Builder of(Kind kind, String sourceKey, UUID paymentId) { return new Builder(kind, sourceKey, paymentId); }

    public static final class Builder {
        private final Kind kind; private final String key; private final UUID paymentId;
        private final List<Line> lines = new ArrayList<>();
        private Builder(Kind kind, String key, UUID paymentId) { this.kind = kind; this.key = key; this.paymentId = paymentId; }

        public Builder debit(Account a, long amount) { return line(a, amount); }
        public Builder credit(Account a, long amount) { return line(a, Math.negateExact(amount)); }
        /** Lines of zero are left out: a payment without a fee has two lines, not three. */
        private Builder line(Account a, long signed) { if (signed != 0) lines.add(new Line(a, signed)); return this; }
        public boolean isEmpty() { return lines.isEmpty(); }
        public Journal build() { return new Journal(key, kind, paymentId, lines); }
    }
}
