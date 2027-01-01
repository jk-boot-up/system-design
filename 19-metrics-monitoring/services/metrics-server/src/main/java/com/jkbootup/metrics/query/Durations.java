package com.jkbootup.metrics.query;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** {@code 1h30m}, {@code 15s}, {@code 200ms}: the notation of queries and of the configuration. */
public final class Durations {
    static final Pattern FORM = Pattern.compile("(?:\\d+(?:ms|[smhdw]))+");
    private static final Pattern PART = Pattern.compile("(\\d+)(ms|[smhdw])");

    private Durations() {
    }

    public static long millis(String text) {
        if (!FORM.matcher(text).matches()) throw new QueryException("not a duration: '" + text + "'; write 30s, 5m or 1h30m");
        Matcher m = PART.matcher(text);
        long sum = 0;
        while (m.find()) sum += Long.parseLong(m.group(1)) * switch (m.group(2)) {
            case "ms" -> 1L;
            case "s" -> 1000L;
            case "m" -> 60_000L;
            case "h" -> 3_600_000L;
            case "d" -> 86_400_000L;
            default -> 604_800_000L;
        };
        return sum;
    }

    public static String text(long ms) {
        if (ms == 0) return "0s";
        StringBuilder b = new StringBuilder();
        long[] size = {86_400_000, 3_600_000, 60_000, 1000, 1};
        String[] unit = {"d", "h", "m", "s", "ms"};
        for (int i = 0; i < size.length; i++) {
            if (ms / size[i] > 0) b.append(ms / size[i]).append(unit[i]);
            ms %= size[i];
        }
        return b.toString();
    }
}
