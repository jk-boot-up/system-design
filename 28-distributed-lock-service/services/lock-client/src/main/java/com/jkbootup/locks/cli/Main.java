package com.jkbootup.locks.cli;

import java.security.Security;
import java.util.HashMap;
import java.util.Map;

/** The programs around the lock service: a worker that uses it, a load test, and the comparison with other kinds of lock. */
public final class Main {
    private Main() { }

    public static void main(String[] args) throws Exception {
        Security.setProperty("networkaddress.cache.ttl", "1");            // a restarted node may have a new address
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        Map<String, String> options = new HashMap<>();
        for (int i = 1; i + 1 < args.length; i += 2) options.put(args[i].replaceFirst("^--", ""), args[i + 1]);
        switch (args.length == 0 ? "" : args[0]) {
            case "worker" -> Worker.run(options);
            case "stock" -> Worker.stock(options);
            case "load" -> LoadTest.run(options);
            case "compare" -> Comparison.run(options);
            default -> {
                System.err.println("use: worker | stock | load | compare, followed by --name value pairs");
                System.exit(64);
            }
        }
        System.exit(0);
    }

    static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }
}
