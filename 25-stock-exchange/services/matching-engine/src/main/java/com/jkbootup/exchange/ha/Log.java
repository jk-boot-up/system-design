package com.jkbootup.exchange.ha;

/** One JSON object on each line. Only for things that happen rarely: the hot path does not log. */
public final class Log {
    private Log() {}

    public static void info(String node, String event, Object... pairs) {
        StringBuilder b = new StringBuilder("{\"time\":\"").append(java.time.Instant.now()).append("\",\"node\":\"").append(node)
                .append("\",\"event\":\"").append(escape(event)).append('"');
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            b.append(",\"").append(pairs[i]).append("\":");
            Object v = pairs[i + 1];
            if (v instanceof Number || v instanceof Boolean) b.append(v);
            else b.append('"').append(escape(String.valueOf(v))).append('"');
        }
        System.out.println(b.append('}'));
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ");
    }
}
