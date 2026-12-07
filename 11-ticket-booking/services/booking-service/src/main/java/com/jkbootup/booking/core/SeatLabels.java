package com.jkbootup.booking.core;

/** Seat names: row letters (A..Z, AA..) and a number, e.g. {@code C-12}. */
public final class SeatLabels {
    private SeatLabels() {}

    public static String rowName(int row) {
        StringBuilder sb = new StringBuilder();
        for (int r = row; r >= 0; r = r / 26 - 1) sb.insert(0, (char) ('A' + r % 26));
        return sb.toString();
    }

    public static String seat(int row, int number) { return rowName(row) + "-" + number; }

    public static boolean valid(String s) { return s != null && s.matches("[A-Z]{1,3}-[0-9]{1,4}"); }
}
