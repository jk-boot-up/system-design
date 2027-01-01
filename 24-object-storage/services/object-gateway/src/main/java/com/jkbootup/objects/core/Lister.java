package com.jkbootup.objects.core;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Lists a flat, ordered set of keys as if it had folders. Keys that share the part up to the next delimiter are answered as one common prefix, and the
 * scan then jumps behind all of them. Without the jump, a listing of ten folders with a million keys each would read ten million keys.
 */
public final class Lister {
    /** Up to {@code limit} entries in key order, starting at {@code from} (itself included or not) and below {@code before} (null: no end). */
    public record Range(String from, boolean inclusive, String before, int limit) {}

    public record Result<T>(List<T> items, List<String> commonPrefixes, String next) {}

    private Lister() {}

    public static <T> Result<T> list(String prefix, String delimiter, String after, int limit, Function<Range, List<T>> source, Function<T, String> keyOf) {
        List<T> items = new ArrayList<>();
        List<String> folders = new ArrayList<>();
        String end = prefix.isEmpty() ? null : successor(prefix), from = prefix, last = null;
        boolean inclusive = true;
        if (after != null && compare(after, prefix) >= 0) {
            boolean folder = delimiter != null && after.length() > prefix.length() && after.endsWith(delimiter) && after.startsWith(prefix)
                    && after.indexOf(delimiter, prefix.length()) == after.length() - delimiter.length();
            from = folder ? successor(after) : after;            // the last page ended with a folder: go on behind it, not inside it
            inclusive = folder;
        }
        while (from != null) {
            int room = limit - items.size() - folders.size();
            // With a delimiter a page may be all one folder, so ask for few at a time and jump early.
            int ask = delimiter == null ? room + 1 : Math.min(room + 1, 100);
            List<T> page = source.apply(new Range(from, inclusive, end, ask));
            String jump = null;
            for (T t : page) {
                if (items.size() + folders.size() == limit) return new Result<>(items, folders, last);
                String key = keyOf.apply(t);
                int cut = delimiter == null ? -1 : key.indexOf(delimiter, prefix.length());
                if (cut >= 0) {
                    last = key.substring(0, cut + delimiter.length());
                    folders.add(last);
                    jump = successor(last);
                    break;
                }
                items.add(t);
                last = key;
            }
            if (jump != null) {
                from = jump;
                inclusive = true;
            } else if (page.size() < ask) {
                break;
            } else {
                from = last;
                inclusive = false;
            }
        }
        return new Result<>(items, folders, null);
    }

    /** The smallest string that is larger than every string with this prefix, in the order of UTF-8 bytes; null when there is none. */
    public static String successor(String prefix) {
        int end = prefix.length();
        while (end > 0) {
            int last = prefix.codePointBefore(end);
            end -= Character.charCount(last);
            if (last == Character.MAX_CODE_POINT) continue;
            int next = last + 1 == Character.MIN_SURROGATE ? Character.MAX_SURROGATE + 1 : last + 1;    // surrogates are no characters
            return prefix.substring(0, end) + Character.toString(next);
        }
        return null;
    }

    /** The order of the database (collation "C"): by code point. {@link String#compareTo} differs for characters beyond the basic plane. */
    public static int compare(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            int x = a.codePointAt(i), y = b.codePointAt(j);
            if (x != y) return Integer.compare(x, y);
            i += Character.charCount(x);
            j += Character.charCount(y);
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }
}
