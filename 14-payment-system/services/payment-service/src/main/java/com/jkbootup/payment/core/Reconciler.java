package com.jkbootup.payment.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Compares the provider's settlement report with our own operations. Pure: rows in, findings out. What to do about a finding is decided by the
 * caller, how to book it by {@link #book}.
 *
 * <p>The provider's report describes the money that reaches the bank, so for the bank account the report is right even where we disagree.
 * The part we cannot explain goes to suspense, where it stays visible until a person resolves it.
 */
public final class Reconciler {
    private Reconciler() {}

    public enum Finding {
        /** Both sides say the same. */ MATCHED,
        /** The provider moved the money, we still wait for an answer: the report is the answer. */ PENDING_HERE,
        /** Both know it, with different amounts. */ AMOUNT_DIFFERS,
        /** The provider moved money for something we never asked for. */ UNKNOWN_HERE,
        /** We were told it failed, the report says it succeeded. */ CONTRADICTED,
        /** We booked it, the report does not have it. */ MISSING_AT_PROVIDER
    }

    public enum OurStatus { PENDING, SUCCEEDED, FAILED }

    /** One line of the report. {@code gross} and {@code fee} are positive; the type says which way the money went. */
    public record Row(String providerRef, String operationKey, OperationType type, long gross, long fee, String currency) {
        public Row {
            if (type != OperationType.CAPTURE && type != OperationType.REFUND) throw new IllegalArgumentException("a report holds captures and refunds, not " + type);
            if (gross <= 0 || fee < 0) throw new IllegalArgumentException("bad amounts in report line " + providerRef);
        }
        /** What the row means for the bank account before fees: a capture brings money, a refund takes it. */
        long signed() { return type == OperationType.CAPTURE ? gross : -gross; }
    }

    public record Ours(UUID operationId, OperationType type, OurStatus status, long amount, String currency, boolean settled) {
        long signed() { return type == OperationType.CAPTURE ? amount : -amount; }
    }

    public record Result(Finding finding, Row row, Ours ours) {
        /** What suspense receives, as a signed ledger amount: the part of the bank movement that our books do not explain. */
        public long suspense() {
            return switch (finding) {
                case MATCHED, PENDING_HERE, MISSING_AT_PROVIDER -> 0;
                case AMOUNT_DIFFERS -> ours.signed() - row.signed();
                case UNKNOWN_HERE, CONTRADICTED -> -row.signed();
            };
        }
        long receivable() {
            return switch (finding) {
                case MATCHED, PENDING_HERE, AMOUNT_DIFFERS -> -ours.signed();
                default -> 0;
            };
        }
        public String currency() { return row != null ? row.currency() : ours.currency(); }
    }

    /**
     * @param report the rows of the day that no earlier run has booked
     * @param known our operations that the report mentions, by id
     * @param expected operations that succeeded early enough to be in this report and are not settled yet
     */
    public static List<Result> compare(List<Row> report, Map<UUID, Ours> known, Collection<Ours> expected) {
        List<Result> out = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        Set<String> refs = new HashSet<>();
        for (Row row : report) {
            if (!refs.add(row.providerRef())) continue;               // the same line twice in one file is a copy, not a second movement
            UUID key = parse(row.operationKey());
            Ours ours = key == null ? null : known.get(key);
            // An operation that is settled already, or twice in this file under two references, was charged twice by the provider.
            boolean explained = ours != null && ours.type() == row.type() && ours.currency().equals(row.currency()) && !ours.settled() && seen.add(ours.operationId());
            out.add(explained ? new Result(classify(row, ours), row, ours) : new Result(Finding.UNKNOWN_HERE, row, null));
        }
        for (Ours o : expected) if (!seen.contains(o.operationId())) out.add(new Result(Finding.MISSING_AT_PROVIDER, null, o));
        return out;
    }

    private static Finding classify(Row row, Ours ours) {
        if (ours.status() == OurStatus.FAILED) return Finding.CONTRADICTED;
        if (row.gross() != ours.amount()) return Finding.AMOUNT_DIFFERS;
        return ours.status() == OurStatus.PENDING ? Finding.PENDING_HERE : Finding.MATCHED;
    }

    private static UUID parse(String key) {
        try { return UUID.fromString(key); } catch (IllegalArgumentException e) { return null; }
    }

    /** One settlement journal per currency: the bank and the provider's fee by the report, the receivable by our books, the rest to suspense. */
    public static List<Journal> book(String runKey, List<Result> results) {
        Map<String, long[]> sums = new HashMap<>();                    // currency -> bank, fees, receivable, suspense
        for (Result r : results) {
            if (r.row() == null) continue;
            long[] s = sums.computeIfAbsent(r.currency(), _ -> new long[4]);
            s[0] = Math.addExact(s[0], r.row().signed() - r.row().fee());
            s[1] = Math.addExact(s[1], r.row().fee());
            s[2] = Math.addExact(s[2], r.receivable());
            s[3] = Math.addExact(s[3], r.suspense());
        }
        List<Journal> journals = new ArrayList<>();
        sums.forEach((c, s) -> {
            var b = Journal.of(Journal.Kind.SETTLEMENT, "settlement:" + runKey + ":" + c, null)
                    .debit(Account.bank(c), s[0]).debit(Account.providerFees(c), s[1]).debit(Account.providerReceivable(c), s[2]).debit(Account.suspense(c), s[3]);
            if (!b.isEmpty()) journals.add(b.build());
        });
        return journals;
    }
}
