package com.jkbootup.payment.core;

import static com.jkbootup.payment.core.OperationType.*;
import static com.jkbootup.payment.core.Reconciler.Finding.*;
import static com.jkbootup.payment.core.Reconciler.OurStatus.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.payment.core.Reconciler.Ours;
import com.jkbootup.payment.core.Reconciler.OurStatus;
import com.jkbootup.payment.core.Reconciler.Result;
import com.jkbootup.payment.core.Reconciler.Row;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReconcilerTest {
    private static UUID id(int n) { return new UUID(0, n); }
    private static Row row(int n, OperationType t, long gross, long fee) { return new Row("ref" + n, id(n).toString(), t, gross, fee, "EUR"); }
    private static Ours ours(int n, OperationType t, OurStatus s, long amount) { return new Ours(id(n), t, s, amount, "EUR", false); }
    private static Map<UUID, Ours> map(Ours... o) { Map<UUID, Ours> m = new HashMap<>(); for (Ours x : o) m.put(x.operationId(), x); return m; }
    private static long sum(List<Journal> journals, String account) {
        return journals.stream().flatMap(j -> j.lines().stream()).filter(l -> l.account().code().startsWith(account)).mapToLong(Journal.Line::amount).sum();
    }

    @Test void aCleanDayMovesTheReceivableToTheBank() {
        var r = Reconciler.compare(List.of(row(1, CAPTURE, 10_000, 130), row(2, REFUND, 3_000, 0)), map(ours(1, CAPTURE, SUCCEEDED, 10_000), ours(2, REFUND, SUCCEEDED, 3_000)), List.of());
        assertThat(r).extracting(Result::finding).containsExactly(MATCHED, MATCHED);
        var books = Reconciler.book("run", r);
        assertThat(sum(books, "bank")).isEqualTo(6_870);
        assertThat(sum(books, "provider_fees")).isEqualTo(130);
        assertThat(sum(books, "provider_receivable")).isEqualTo(-7_000);
        assertThat(sum(books, "suspense")).isZero();
    }

    @Test void oneMissingUnitGoesToSuspense() {
        var r = Reconciler.compare(List.of(row(1, CAPTURE, 4_999, 70)), map(ours(1, CAPTURE, SUCCEEDED, 5_000)), List.of());
        assertThat(r.getFirst().finding()).isEqualTo(AMOUNT_DIFFERS);
        var books = Reconciler.book("run", r);
        assertThat(sum(books, "provider_receivable")).isEqualTo(-5_000);
        assertThat(sum(books, "suspense")).isEqualTo(1);
    }

    @Test void moneyNobodyAskedForIsUnknownAndNotOurs() {
        var r = Reconciler.compare(List.of(new Row("x", "not-a-uuid", CAPTURE, 700, 0, "EUR"), row(9, CAPTURE, 50, 0)), Map.of(), List.of());
        assertThat(r).extracting(Result::finding).containsExactly(UNKNOWN_HERE, UNKNOWN_HERE);
        assertThat(sum(Reconciler.book("run", r), "suspense")).isEqualTo(-750);
    }

    @Test void aSecondChargeForTheSameOperationIsNotExplainedByTheFirstOne() {
        Row again = new Row("other-ref", id(1).toString(), CAPTURE, 500, 0, "EUR");
        var r = Reconciler.compare(List.of(row(1, CAPTURE, 500, 0), again), map(ours(1, CAPTURE, SUCCEEDED, 500)), List.of());
        assertThat(r).extracting(Result::finding).containsExactly(MATCHED, UNKNOWN_HERE);
        var settledBefore = new Ours(id(1), CAPTURE, SUCCEEDED, 500, "EUR", true);
        assertThat(Reconciler.compare(List.of(again), map(settledBefore), List.of())).extracting(Result::finding).containsExactly(UNKNOWN_HERE);
    }

    @Test void theSameLineTwiceIsACopy() {
        assertThat(Reconciler.compare(List.of(row(1, CAPTURE, 500, 0), row(1, CAPTURE, 500, 0)), map(ours(1, CAPTURE, SUCCEEDED, 500)), List.of())).hasSize(1);
    }

    @Test void whatWeBookedButTheReportDoesNotHave() {
        Ours o = ours(1, CAPTURE, SUCCEEDED, 500);
        var r = Reconciler.compare(List.of(), Map.of(), List.of(o));
        assertThat(r).extracting(Result::finding).containsExactly(MISSING_AT_PROVIDER);
        assertThat(Reconciler.book("run", r)).isEmpty();
    }

    @Test void aFailureThatTheReportContradicts() {
        var r = Reconciler.compare(List.of(row(1, CAPTURE, 500, 0)), map(ours(1, CAPTURE, FAILED, 500)), List.of());
        assertThat(r).extracting(Result::finding).containsExactly(CONTRADICTED);
        assertThat(sum(Reconciler.book("run", r), "suspense")).isEqualTo(-500);
    }

    /** Random reports with every kind of mistake: the journals balance (or could not be built), the bank follows the report, and suspense is the sum of the findings. */
    @Test void randomDaysAlwaysBalance() {
        Random random = new Random(11);
        for (int day = 0; day < 500; day++) {
            List<Row> report = new ArrayList<>();
            Map<UUID, Ours> known = new HashMap<>();
            long bank = 0;
            for (int i = 1; i <= 40; i++) {
                OperationType t = random.nextInt(4) == 0 ? REFUND : CAPTURE;
                long amount = 1 + random.nextInt(10_000);
                if (random.nextInt(8) > 0) known.put(id(i), ours(i, t, random.nextInt(9) == 0 ? FAILED : SUCCEEDED, amount));
                long gross = random.nextInt(8) == 0 ? amount + 1 + random.nextInt(5) : amount, fee = random.nextInt(50);
                report.add(row(i, t, gross, fee));
                bank += (t == CAPTURE ? gross : -gross) - fee;
            }
            var results = Reconciler.compare(report, known, List.of());
            var books = Reconciler.book("run", results);
            assertThat(sum(books, "bank")).isEqualTo(bank);
            assertThat(sum(books, "suspense")).isEqualTo(results.stream().mapToLong(Result::suspense).sum());
        }
    }
}
