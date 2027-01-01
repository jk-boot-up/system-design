package com.jkbootup.adclicks.report;

/** Who asks. An ad id begins with the name of its advertiser, so the permission needs no look-up. */
record Caller(String advertiser) {
    boolean isOperator() {
        return advertiser.equals("*");
    }

    boolean maySee(String adId) {
        return isOperator() || adId.startsWith(advertiser + ".");
    }

    /** For a LIKE condition. Advertiser names contain only letters, digits and '-', so there is nothing to escape. */
    String adPattern() {
        return isOperator() ? "%" : advertiser + ".%";
    }
}
