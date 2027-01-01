package com.jkbootup.locks.cli;

import com.jkbootup.locks.client.Grant;
import com.jkbootup.locks.client.LockClient;
import com.jkbootup.locks.client.LockSession;
import com.jkbootup.locks.compare.DatabaseLock;
import com.jkbootup.locks.compare.RedisLock;

import redis.clients.jedis.RedisClient;

import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The same work, take an own lock and give it back, on three kinds of lock. */
final class Comparison {
    private Comparison() { }

    static void run(Map<String, String> o) throws Exception {
        long seconds = Long.parseLong(o.getOrDefault("seconds", "6"));
        int clients = Integer.parseInt(o.getOrDefault("clients", "16"));
        System.out.println("| Lock | Clients | Operations per second | p50 ms | p95 ms | p99 ms | max ms | Errors |");
        System.out.println("|---|---:|---:|---:|---:|---:|---:|---:|");

        RedisClient redis = RedisClient.create(Main.env("REDIS_HOST", "localhost"), Integer.parseInt(Main.env("REDIS_PORT", "21879")));
        RedisLock r = new RedisLock(redis);
        LoadTest.Step onRedis = (c, turn) -> {
            if (!r.acquire("own-" + c, "holder-" + turn, 10_000) || !r.release("own-" + c, "holder-" + turn)) throw new IllegalStateException();
        };
        LoadTest.phase("warm-up, not counted", clients, 2, 2, onRedis);
        LoadTest.phase("one Redis, key that expires", clients, seconds, 2, onRedis);

        List<Connection> connections = new ArrayList<>();
        List<DatabaseLock> rows = new ArrayList<>();
        for (int i = 0; i < clients; i++) {
            Connection c = DriverManager.getConnection(Main.env("DB_URL", "jdbc:postgresql://localhost:21832/stock"), Main.env("DB_USER", "stock"), Main.env("DB_PASSWORD", "stock"));
            if (i == 0) DatabaseLock.createTable(c);
            connections.add(c);
            rows.add(new DatabaseLock(c));
        }
        LoadTest.Step onDatabase = (c, turn) -> {
            long token = rows.get(c).acquire("own-" + c, "holder", 10_000).orElseThrow();
            if (!rows.get(c).release("own-" + c, token)) throw new IllegalStateException();
        };
        LoadTest.phase("warm-up, not counted", clients, 2, 2, onDatabase);
        LoadTest.phase("one PostgreSQL, a row", clients, seconds, 2, onDatabase);
        for (Connection c : connections) c.close();

        LockClient client = Worker.client();
        List<LockSession> sessions = new ArrayList<>();
        for (int i = 0; i < clients; i++) sessions.add(client.openSession("compare-" + i, Duration.ofSeconds(30)));
        LoadTest.Step here = (c, turn) -> {
            Grant g = sessions.get(c).acquire("compare/own-" + c, Duration.ZERO).orElseThrow();
            sessions.get(c).release(g);
        };
        LoadTest.phase("warm-up, not counted", clients, 2, 2, here);
        LoadTest.phase("this service, five nodes", clients, seconds, 2, here);
        sessions.forEach(LockSession::close);
        redis.close();
    }
}
