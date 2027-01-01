package com.jkbootup.payment.provider;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

/**
 * The provider's books, in memory. The rule that everything else leans on is {@link #operate}: one idempotency key moves money once, and asking
 * again returns the answer of the one time it happened.
 */
final class Provider {
    record Token(String token, TestCard card, String last4) {}
    record Request(String type, long amount, String currency, String cardToken, String chargeRef) {}
    record Operation(String key, Request request, boolean succeeded, String providerRef, String code, TestCard card, long atMillis) {}
    private record ReportRow(LocalDate date, String line) {}
    private static final class Charge {
        final Token token; final long authorized; final String currency;
        long captured, refunded; boolean voided;
        Charge(Token t, long a, String c) { token = t; authorized = a; currency = c; }
    }

    static final class BadRequest extends RuntimeException { BadRequest(String m) { super(m); } }

    private final Clock clock;
    private final Consumer<Operation> onDone;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Token> tokens = new ConcurrentHashMap<>();
    private final Map<String, Charge> charges = new ConcurrentHashMap<>();
    private final Map<String, Operation> operations = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<ReportRow> report = new ConcurrentLinkedQueue<>();

    Provider(Clock clock, Consumer<Operation> onDone) { this.clock = clock; this.onDone = onDone; }

    Token tokenize(String number) {
        String digits = number == null ? "" : number.replaceAll("[ -]", "");
        if (!TestCard.checkDigit(digits)) throw new BadRequest("the card number is not valid");
        Token t = new Token("tok_" + randomText(24), TestCard.of(digits), digits.substring(digits.length() - 4));      // the number itself is forgotten here
        tokens.put(t.token(), t);
        return t;
    }

    /** The map's own lock per key makes two simultaneous calls with one key into one operation. */
    Operation operate(String key, Request r) {
        boolean[] fresh = new boolean[1];
        Operation done = operations.computeIfAbsent(key, k -> { fresh[0] = true; return perform(k, r); });
        if (!done.request().equals(r)) throw new BadRequest("this key was used for a different request");
        if (fresh[0]) onDone.accept(done);
        return done;
    }

    Operation find(String key) { return operations.get(key); }

    private Operation perform(String key, Request r) {
        if (r.amount() <= 0) throw new BadRequest("amount must be positive");
        if (r.type().equals("AUTHORIZE")) {
            Token t = tokens.get(r.cardToken());
            if (t == null) return failed(key, r, TestCard.APPROVED, "unknown_card_token");
            if (t.card() == TestCard.DECLINED) return failed(key, r, t.card(), "card_declined");
            String ref = "ch_" + randomText(20);
            charges.put(ref, new Charge(t, r.amount(), r.currency()));
            return new Operation(key, r, true, ref, null, t.card(), clock.millis());
        }
        Charge c = charges.get(r.chargeRef() == null ? "" : r.chargeRef());
        if (c == null) return failed(key, r, TestCard.APPROVED, "unknown_charge");
        TestCard card = c.token.card();
        synchronized (c) {
            if (!c.currency.equals(r.currency())) return failed(key, r, card, "wrong_currency");
            switch (r.type()) {
                case "CAPTURE" -> {
                    if (c.voided || c.captured > 0 || r.amount() > c.authorized) return failed(key, r, card, "not_capturable");
                    c.captured = r.amount();
                    String ref = "cap_" + randomText(20);
                    long reported = card == TestCard.REPORT_DIFFERS ? r.amount() - 1 : r.amount();
                    // The provider's price: 1.2 percent and 10 units, rounded up.
                    row(ref, key, "CAPTURE", reported, (reported * 120 + 9_999) / 10_000 + 10, r.currency());
                    return new Operation(key, r, true, ref, null, card, clock.millis());
                }
                case "VOID" -> {
                    if (c.voided || c.captured > 0) return failed(key, r, card, "not_voidable");
                    c.voided = true;
                    return new Operation(key, r, true, "void_" + randomText(20), null, card, clock.millis());
                }
                case "REFUND" -> {
                    if (card == TestCard.REFUND_FAILS) return failed(key, r, card, "refund_refused_by_bank");
                    if (c.refunded + r.amount() > c.captured) return failed(key, r, card, "more_than_captured");
                    c.refunded += r.amount();
                    String ref = "ref_" + randomText(20);
                    row(ref, key, "REFUND", r.amount(), 0, r.currency());
                    return new Operation(key, r, true, ref, null, card, clock.millis());
                }
                default -> throw new BadRequest("unknown type");
            }
        }
    }

    /** Money that arrives without anybody having asked for it: a mistake at the provider, for the reconciliation to find. */
    String strayCapture(long amount, String currency) {
        String ref = "cap_" + randomText(20);
        row(ref, "unknown-" + randomText(8), "CAPTURE", amount, 0, currency);
        return ref;
    }

    String report(LocalDate day) {
        List<String> rows = new ArrayList<>();
        for (ReportRow r : report) if (r.date().equals(day)) rows.add(r.line());
        StringBuilder b = new StringBuilder("provider_ref,operation_key,type,gross_minor,fee_minor,currency\n");
        rows.forEach(r -> b.append(r).append('\n'));
        return b.append("end,").append(rows.size()).append('\n').toString();
    }

    /** How often money really moved: what a test compares with the caller's books. */
    Map<String, Object> totals() {
        long captures = 0, captured = 0, refunds = 0, refunded = 0;
        for (Operation o : operations.values()) {
            if (!o.succeeded()) continue;
            if (o.request().type().equals("CAPTURE")) { captures++; captured += o.request().amount(); }
            if (o.request().type().equals("REFUND")) { refunds++; refunded += o.request().amount(); }
        }
        return Map.of("operations", operations.size(), "captures", captures, "capturedMinor", captured, "refunds", refunds, "refundedMinor", refunded);
    }

    private void row(String ref, String key, String type, long gross, long fee, String currency) {
        report.add(new ReportRow(LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC), String.join(",", ref, key, type, Long.toString(gross), Long.toString(fee), currency)));
    }

    private Operation failed(String key, Request r, TestCard card, String code) { return new Operation(key, r, false, null, code, card, clock.millis()); }

    private String randomText(int n) {
        String letters = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
        StringBuilder b = new StringBuilder(n);
        for (int i = 0; i < n; i++) b.append(letters.charAt(random.nextInt(letters.length())));
        return b.toString();
    }
}
