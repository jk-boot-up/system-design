package com.jkbootup.metrics.server;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** One JSON object per line on standard output. */
public final class Log {
    private static final ObjectMapper JSON = new ObjectMapper();

    private Log() {
    }

    public static void info(String event, Object... fields) {
        write("info", event, fields);
    }

    public static void error(String event, Object... fields) {
        write("error", event, fields);
    }

    private static void write(String level, String event, Object... fields) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("time", Instant.now().toString());
        m.put("level", level);
        m.put("event", event);
        for (int i = 0; i + 1 < fields.length; i += 2) m.put(String.valueOf(fields[i]), String.valueOf(fields[i + 1]));
        System.out.println(JSON.valueToTree(m));
    }
}
