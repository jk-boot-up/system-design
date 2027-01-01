package com.jkbootup.exchange.core;

/**
 * Money and shares of every account, and what open orders have already promised. The check runs in the same thread as matching, just before it, so no
 * second order can spend the same money in between. Money is whole cents in a long; there are no fractions to round.
 */
final class Accounts {
    final int instruments;
    final long[] cash, cashReserved;
    final long[] shares, sharesReserved;            // account × instruments + symbol

    Accounts(int accounts, int instruments) {
        this.instruments = instruments;
        cash = new long[accounts];
        cashReserved = new long[accounts];
        shares = new long[accounts * instruments];
        sharesReserved = new long[accounts * instruments];
    }

    int at(int account, int symbol) {
        return account * instruments + symbol;
    }

    /** @param alreadyHeld what a replaced order gives back at the same moment */
    byte check(int account, int symbol, byte side, int price, int quantity, long alreadyHeld) {
        if (side == Rules.BUY) {
            return (long) price * quantity <= cash[account] - cashReserved[account] + alreadyHeld ? Reason.NONE : Reason.INSUFFICIENT_FUNDS;
        }
        int i = at(account, symbol);
        return quantity <= shares[i] - sharesReserved[i] + alreadyHeld ? Reason.NONE : Reason.INSUFFICIENT_SHARES;
    }

    static long holds(byte side, int price, int quantity) {
        return side == Rules.BUY ? (long) price * quantity : quantity;
    }

    void reserve(int account, int symbol, byte side, int price, int quantity) {
        if (side == Rules.BUY) cashReserved[account] += (long) price * quantity;
        else sharesReserved[at(account, symbol)] += quantity;
    }

    void release(int account, int symbol, byte side, int price, int quantity) {
        if (side == Rules.BUY) cashReserved[account] -= (long) price * quantity;
        else sharesReserved[at(account, symbol)] -= quantity;
    }

    /** @param buyerLimit the price the buyer had reserved; the difference to {@code price} becomes free again */
    void settle(int buyer, int seller, int symbol, int price, int buyerLimit, int quantity) {
        long money = (long) price * quantity;
        cashReserved[buyer] -= (long) buyerLimit * quantity;
        cash[buyer] -= money;
        shares[at(buyer, symbol)] += quantity;
        int s = at(seller, symbol);
        sharesReserved[s] -= quantity;
        shares[s] -= quantity;
        cash[seller] += money;
    }
}
