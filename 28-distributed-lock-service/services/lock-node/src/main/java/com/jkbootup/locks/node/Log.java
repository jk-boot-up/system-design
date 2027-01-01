package com.jkbootup.locks.node;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** One JSON object per line on standard output. A logging framework would add four libraries for the dozen lines a node writes in a day. */
public final class Log {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static volatile Object node = "?";
    public static volatile boolean quiet;

    private Log() { }

    public static void node(Object id) {
        node = id;
    }

    public static void info(String message, Object... fields) {
        write("INFO", message, fields);
    }

    public static void warn(String message, Object... fields) {
        write("WARN", message, fields);
    }

    public static void error(String message, Object... fields) {
        write("ERROR", message, fields);
    }

    private static void write(String level, String message, Object... fields) {
        if (quiet) return;
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("time", Instant.now().toString());
        line.put("level", level);
        line.put("node", node);
        line.put("message", message);
        for (int i = 0; i + 1 < fields.length; i += 2) {
            Object v = fields[i + 1];
            line.put(String.valueOf(fields[i]), v instanceof Number || v instanceof Boolean ? v : String.valueOf(v));
        }
        try {
            System.out.println(JSON.writeValueAsString(line));
        } catch (JsonProcessingException e) {
            System.out.println(message);
        }
    }
}
