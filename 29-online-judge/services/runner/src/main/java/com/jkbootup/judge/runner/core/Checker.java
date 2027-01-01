package com.jkbootup.judge.runner.core;

import java.nio.charset.StandardCharsets;

/**
 * Compares a program's output with the expected answer. Works on bytes and walks both sides at once: no strings are built, so a megabyte of
 * output costs no extra memory in the small heap of the agent.
 */
public sealed interface Checker {
    boolean matches(byte[] expected, byte[] actual);

    /** Same tokens in the same order; the amount of white space does not matter. */
    record Tokens() implements Checker {
        public boolean matches(byte[] expected, byte[] actual) {
            Cursor e = new Cursor(expected), a = new Cursor(actual);
            while (true) {
                boolean more = e.next();
                if (more != a.next()) return false;
                if (!more) return true;
                if (!e.sameToken(a)) return false;
            }
        }
    }

    /** Tokens that are numbers may differ by {@code epsilon}, absolutely or relative to the expected value; other tokens must be equal. */
    record Numbers(double epsilon) implements Checker {
        public Numbers {
            if (!(epsilon > 0)) throw new IllegalArgumentException("epsilon must be above zero");
        }

        public boolean matches(byte[] expected, byte[] actual) {
            Cursor e = new Cursor(expected), a = new Cursor(actual);
            while (true) {
                boolean more = e.next();
                if (more != a.next()) return false;
                if (!more) return true;
                if (!e.sameToken(a) && !close(e.token(), a.token())) return false;
            }
        }

        private boolean close(String expected, String actual) {
            if (expected.length() > 64 || actual.length() > 64) return false;
            try {
                double x = Double.parseDouble(expected), y = Double.parseDouble(actual);
                // Written so that a NaN on either side is never close.
                return Math.abs(x - y) <= epsilon * Math.max(1, Math.abs(x)) && Double.isFinite(y);
            } catch (NumberFormatException notANumber) {
                return false;
            }
        }
    }

    static Checker of(String type, double epsilon) {
        return switch (type) {
            case "TOKENS" -> new Tokens();
            case "NUMBERS" -> new Numbers(epsilon);
            default -> throw new IllegalArgumentException("unknown checker " + type);
        };
    }

    /** Walks over the tokens of a byte array. */
    final class Cursor {
        private final byte[] data;
        private int start, end;

        Cursor(byte[] data) { this.data = data; }

        boolean next() {
            start = end;
            while (start < data.length && data[start] >= 0 && data[start] <= ' ') start++;
            end = start;
            while (end < data.length && (data[end] < 0 || data[end] > ' ')) end++;
            return end > start;
        }

        boolean sameToken(Cursor other) {
            return java.util.Arrays.equals(data, start, end, other.data, other.start, other.end);
        }

        String token() { return new String(data, start, end - start, StandardCharsets.UTF_8); }
    }
}
