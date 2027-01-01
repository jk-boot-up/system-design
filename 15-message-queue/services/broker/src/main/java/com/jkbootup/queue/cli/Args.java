package com.jkbootup.queue.cli;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** "words --name value --flag" */
final class Args {
    final List<String> words = new ArrayList<>();
    private final Map<String, String> options = new HashMap<>();

    Args(String[] args) {
        for (int i = 0; i < args.length; i++) {
            if (!args[i].startsWith("--")) words.add(args[i]);
            else if (i + 1 < args.length && !args[i + 1].startsWith("--")) options.put(args[i].substring(2), args[++i]);
            else options.put(args[i].substring(2), "true");
        }
    }

    String word(int i, String what) {
        if (i >= words.size()) throw new IllegalArgumentException("missing: " + what);
        return words.get(i);
    }

    String text(String name, String otherwise) { return options.getOrDefault(name, otherwise); }
    int number(String name, int otherwise) { return options.containsKey(name) ? Integer.parseInt(options.get(name)) : otherwise; }
    long big(String name, long otherwise) { return options.containsKey(name) ? Long.parseLong(options.get(name)) : otherwise; }
    boolean flag(String name) { return "true".equals(options.get(name)); }
}
