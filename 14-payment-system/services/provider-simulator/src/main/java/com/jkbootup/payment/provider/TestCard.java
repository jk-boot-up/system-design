package com.jkbootup.payment.provider;

/** Card numbers that make the simulated provider misbehave in one exact way. All of them pass the check digit; none belongs to a real card. */
public enum TestCard {
    APPROVED("4242424242424242", "is approved"),
    DECLINED("4000000000000002", "is declined"),
    ANSWERS_TOO_LATE("4000000000000010", "is approved, but the answer comes after the caller has given up"),
    LOST_CAPTURE("4000000000000028", "the money is taken, then every answer about it is an error and no webhook comes"),
    WEBHOOKS_REVERSED("4000000000000036", "webhooks come late, three times each, newest before oldest"),
    REPORT_DIFFERS("4000000000000044", "the settlement report shows one unit less than was captured"),
    REFUND_FAILS("4000000000000051", "is approved, but refunds are refused"),
    ONLY_WEBHOOK("4000000000000069", "every direct answer is an error, only the webhook tells the truth");

    private final String number;
    private final String meaning;
    TestCard(String number, String meaning) { this.number = number; this.meaning = meaning; }
    public String number() { return number; }
    public String meaning() { return meaning; }

    /** An unknown number with a correct check digit is approved. */
    static TestCard of(String number) {
        for (TestCard c : values()) if (c.number.equals(number)) return c;
        return APPROVED;
    }

    static boolean checkDigit(String number) {
        if (number == null || !number.matches("\\d{12,19}")) return false;
        int sum = 0;
        for (int i = 0; i < number.length(); i++) {
            int d = number.charAt(number.length() - 1 - i) - '0';
            if (i % 2 == 1) { d *= 2; if (d > 9) d -= 9; }
            sum += d;
        }
        return sum % 10 == 0;
    }
}
