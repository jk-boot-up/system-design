package com.jkbootup.locks.cli;

import com.jkbootup.locks.client.Grant;
import com.jkbootup.locks.client.LockClient;
import com.jkbootup.locks.client.LockSession;
import com.jkbootup.locks.store.StaleTokenException;
import com.jkbootup.locks.store.StockStore;

import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;

/**
 * Adds pieces to the stock of a product under a lock: read, think, write. {@code --think} is the gap in which a pause does its damage. With
 * {@code --fenced no} the store is not shown the token.
 */
final class Worker {
    private static String name;

    private Worker() { }

    private static StockStore store() throws SQLException {
        StockStore s = new StockStore(Main.env("DB_URL", "jdbc:postgresql://localhost:21832/stock"), Main.env("DB_USER", "stock"), Main.env("DB_PASSWORD", "stock"));
        s.createTable();
        return s;
    }

    static LockClient client() {
        return new LockClient(Main.env("LOCK_NODES", "1=http://localhost:21801,2=http://localhost:21802,3=http://localhost:21803,4=http://localhost:21804,5=http://localhost:21805"),
                Main.env("LOCK_TOKEN", "local-operations-token"));
    }

    static void stock(Map<String, String> o) throws SQLException {
        try (StockStore s = store()) {
            if (o.containsKey("set")) s.reset("lamp", Integer.parseInt(o.get("set")));
            System.out.println(s.read("lamp"));
        }
    }

    private static void say(String text) {
        System.out.printf("%s  %-6s %s%n", LocalTime.now().truncatedTo(ChronoUnit.MILLIS), name, text);
    }

    static void run(Map<String, String> o) throws Exception {
        name = o.getOrDefault("name", "worker");
        int add = Integer.parseInt(o.getOrDefault("add", "10"));
        long think = Long.parseLong(o.getOrDefault("think", "0"));
        boolean fenced = !o.getOrDefault("fenced", "yes").equals("no");
        Duration lease = Duration.ofMillis(Long.parseLong(o.getOrDefault("lease", "3000")));
        LockClient client = client();
        try (StockStore store = store()) {
            while (true) {
                try (LockSession session = client.openSession(name, lease)) {
                    Grant g = session.acquire("stock/lamp", Duration.ofSeconds(60)).orElseThrow();
                    int seen = fenced ? store.claim("lamp", g.token()) : store.read("lamp");
                    say("has the lock with token " + g.token() + " and reads " + seen);
                    if (!session.isAlive()) continue;
                    say("checks its lease: alive. Works out " + seen + " + " + add);
                    Thread.sleep(think);
                    if (fenced) store.write("lamp", seen + add, g.token());
                    else store.write("lamp", seen + add);
                    say("wrote " + (seen + add) + (session.isAlive() ? "" : ", and only now sees that its lease is over"));
                    return;
                } catch (StaleTokenException e) {
                    say("was refused by the store: " + e.getMessage() + ". Starts again");
                    think = 0;
                }
            }
        }
    }
}
