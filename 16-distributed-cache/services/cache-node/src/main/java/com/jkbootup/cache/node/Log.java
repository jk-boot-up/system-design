package com.jkbootup.cache.node;

import java.time.Instant;

/** One JSON object per line on standard output. A node has no other dependency, and this is all it needs from a logging library. */
final class Log {
    private static volatile String node = "?";

    private Log() {
    }

    static void nodeName(String id) {
        node = id;
    }

    static void info(String event, Object... pairs) {
        line("INFO", event, pairs);
    }

    static void warn(String event, Object... pairs) {
        line("WARN", event, pairs);
    }

    private static void line(String level, String event, Object... pairs) {
        StringBuilder sb = new StringBuilder(160).append("{\"time\":\"").append(Instant.now()).append("\",\"level\":\"").append(level)
                .append("\",\"node\":\"").append(json(node)).append("\",\"event\":\"").append(json(event)).append('"');
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            sb.append(",\"").append(json(pairs[i].toString())).append("\":");
            if (pairs[i + 1] instanceof Number || pairs[i + 1] instanceof Boolean) sb.append(pairs[i + 1]);
            else sb.append('"').append(json(String.valueOf(pairs[i + 1]))).append('"');
        }
        System.out.println(sb.append('}'));
    }

    static String json(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') sb.append('\\').append(c);
            else if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
            else sb.append(c);
        }
        return sb.toString();
    }
}
