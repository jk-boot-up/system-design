package com.jkbootup.payment.core;

import com.jkbootup.payment.core.Journal.Kind;
import java.util.UUID;

/** Which accounts a business fact touches. All booking rules are here, so an accountant can read one file. */
public final class Bookkeeping {
    private Bookkeeping() {}

    /** Our fee on a capture: a share and a fixed part, but never more than the money that came in. */
    public static Money fee(Money captured, int bps, long fixedMinor) {
        Money fee = captured.basisPoints(bps).plus(Money.of(fixedMinor, captured.currency()));
        return fee.compareTo(captured) > 0 ? captured : fee;
    }

    /** The shopper paid: the provider owes us all of it, we owe the merchant what is left after our fee. */
    public static Journal capture(UUID operation, UUID payment, UUID merchant, Money amount, Money fee) {
        String c = amount.currency();
        return Journal.of(Kind.CAPTURE, "capture:" + operation, payment)
                .debit(Account.providerReceivable(c), amount.minor())
                .credit(Account.merchantPayable(merchant, c), amount.minus(fee).minor())
                .credit(Account.feeRevenue(c), fee.minor())
                .build();
    }

    /** The merchant carries the whole refund; the fee of the capture stays with us because the work was done. */
    public static Journal refund(UUID operation, UUID payment, UUID merchant, Money amount) {
        String c = amount.currency();
        return Journal.of(Kind.REFUND, "refund:" + operation, payment)
                .debit(Account.merchantPayable(merchant, c), amount.minor())
                .credit(Account.providerReceivable(c), amount.minor())
                .build();
    }

    public static Journal payout(UUID payout, UUID merchant, Money amount) {
        String c = amount.currency();
        return Journal.of(Kind.PAYOUT, "payout:" + payout, null)
                .debit(Account.merchantPayable(merchant, c), amount.minor())
                .credit(Account.bank(c), amount.minor())
                .build();
    }

    /** Somebody found the reason for a difference: it leaves suspense for the account where it belongs. */
    public static Journal adjustment(String breakId, String currency, long suspenseAmount, Account target) {
        return Journal.of(Kind.ADJUSTMENT, "break:" + breakId, null)
                .debit(target, suspenseAmount)
                .credit(Account.suspense(currency), suspenseAmount)
                .build();
    }
}
