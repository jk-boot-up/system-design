package com.jkbootup.payment.core;

import java.util.UUID;

/**
 * A ledger account. The code is its name and holds the currency, because amounts of two currencies are never added.
 * Amounts are signed: a debit is positive, a credit negative. So assets and expenses grow upwards, debts and revenue downwards, and
 * "every journal adds up to zero" is one plain sum.
 */
public record Account(String code, Kind kind, String currency, UUID merchantId) {
    public enum Kind { ASSET, LIABILITY, REVENUE, EXPENSE }

    /** Money the provider has collected for us and still has to pay out. */
    public static Account providerReceivable(String currency) { return new Account("provider_receivable:" + currency, Kind.ASSET, currency, null); }
    public static Account bank(String currency) { return new Account("bank:" + currency, Kind.ASSET, currency, null); }
    /** What we owe a merchant. */
    public static Account merchantPayable(UUID merchant, String currency) { return new Account("merchant_payable:" + merchant + ":" + currency, Kind.LIABILITY, currency, merchant); }
    public static Account feeRevenue(String currency) { return new Account("fee_revenue:" + currency, Kind.REVENUE, currency, null); }
    public static Account providerFees(String currency) { return new Account("provider_fees:" + currency, Kind.EXPENSE, currency, null); }
    /** Money that moved but that nobody can explain yet. Every open difference of the reconciliation sits here, in the open. */
    public static Account suspense(String currency) { return new Account("suspense:" + currency, Kind.LIABILITY, currency, null); }
    public static Account writeOff(String currency) { return new Account("write_off:" + currency, Kind.EXPENSE, currency, null); }
}
