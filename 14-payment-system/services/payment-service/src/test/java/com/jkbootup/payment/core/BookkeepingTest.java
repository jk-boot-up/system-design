package com.jkbootup.payment.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.payment.core.Journal.Kind;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BookkeepingTest {
    private final UUID op = new UUID(1, 1), payment = new UUID(1, 2), merchant = new UUID(1, 3);

    @Test void aCaptureOfAHundredEuros() {
        Journal j = Bookkeeping.capture(op, payment, merchant, Money.of(10_000, "EUR"), Bookkeeping.fee(Money.of(10_000, "EUR"), 290, 30));
        assertThat(j.lines()).extracting(l -> l.account().code().split(":")[0], Journal.Line::amount)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("provider_receivable", 10_000L), org.assertj.core.groups.Tuple.tuple("merchant_payable", -9_680L), org.assertj.core.groups.Tuple.tuple("fee_revenue", -320L));
    }

    @Test void theFeeNeverExceedsThePayment() {
        assertThat(Bookkeeping.fee(Money.of(20, "EUR"), 290, 30).minor()).isEqualTo(20);
        assertThat(Bookkeeping.capture(op, payment, merchant, Money.of(20, "EUR"), Money.of(20, "EUR")).lines()).hasSize(2);
    }

    @Test void aJournalThatDoesNotBalanceCannotExist() {
        assertThatThrownBy(() -> Journal.of(Kind.CAPTURE, "x", null).debit(Account.bank("EUR"), 100).credit(Account.feeRevenue("EUR"), 99).build()).hasMessageContaining("off by 1 EUR");
        assertThatThrownBy(() -> Journal.of(Kind.CAPTURE, "x", null).debit(Account.bank("EUR"), 100).build()).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void eachCurrencyHasToBalanceOnItsOwn() {
        assertThatThrownBy(() -> Journal.of(Kind.CAPTURE, "x", null).debit(Account.bank("EUR"), 100).credit(Account.bank("USD"), 100).build()).isInstanceOf(IllegalArgumentException.class);
    }

    /** Random days of business: whatever happens, all accounts add up to zero and the merchant's balance is what a pocket calculator says. */
    @Test void aRandomDayBalances() {
        Random random = new Random(7);
        Map<String, Long> books = new HashMap<>();
        long owed = 0;
        for (int i = 0; i < 5_000; i++) {
            Money amount = Money.of(1 + random.nextInt(100_000), "EUR");
            Money fee = Bookkeeping.fee(amount, random.nextInt(400), random.nextInt(50));
            Journal j;
            switch (random.nextInt(3)) {
                case 0 -> { j = Bookkeeping.capture(op, payment, merchant, amount, fee); owed += amount.minor() - fee.minor(); }
                case 1 -> { j = Bookkeeping.refund(op, payment, merchant, amount); owed -= amount.minor(); }
                default -> { j = Bookkeeping.payout(op, merchant, amount); owed -= amount.minor(); }
            }
            j.lines().forEach(l -> books.merge(l.account().code(), l.amount(), Long::sum));
        }
        assertThat(books.values().stream().mapToLong(Long::longValue).sum()).isZero();
        assertThat(-books.get(Account.merchantPayable(merchant, "EUR").code())).isEqualTo(owed);
    }
}
