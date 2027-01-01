package com.jkbootup.locks.node;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/** Settings from environment variables. Secrets have no default: a node without them does not start. */
public record NodeConfig(int id, Map<Integer, InetSocketAddress> peers, Map<Integer, String> publicUrls, Path data, int httpPort, int peerPort,
                         String peerSecret, String clientTokens, long heartbeatMs, long electionMinMs, long electionMaxMs, long snapshotEvery) {

    public static NodeConfig from(Function<String, String> env) {
        String host = env.apply("HOSTNAME");
        String id = need(env, "LOCKS_NODE_ID");
        Map<Integer, InetSocketAddress> peers = new TreeMap<>();
        for (String p : need(env, "LOCKS_PEERS").split(",")) {                          // 1=lock-1:7000,2=lock-2:7000
            String[] kv = p.trim().split("=", 2);
            int colon = kv[1].lastIndexOf(':');
            peers.put(Integer.parseInt(kv[0]), InetSocketAddress.createUnresolved(kv[1].substring(0, colon), Integer.parseInt(kv[1].substring(colon + 1))));
        }
        Map<Integer, String> urls = new TreeMap<>();
        String given = or(env, "LOCKS_PUBLIC_URLS", "");
        if (!given.isBlank()) {
            for (String p : given.split(",")) {
                String[] kv = p.trim().split("=", 2);
                urls.put(Integer.parseInt(kv[0]), kv[1]);
            }
        }
        String secret = need(env, "LOCKS_PEER_SECRET");
        if (secret.length() < 32) throw new IllegalArgumentException("LOCKS_PEER_SECRET must have at least 32 characters");
        return new NodeConfig(id.equals("from-hostname") ? Integer.parseInt(host.substring(host.lastIndexOf('-') + 1)) + 1 : Integer.parseInt(id),
                peers, urls, Path.of(or(env, "LOCKS_DATA", "/data")), Integer.parseInt(or(env, "LOCKS_HTTP_PORT", "8080")),
                Integer.parseInt(or(env, "LOCKS_PEER_PORT", "7000")), secret, need(env, "LOCKS_CLIENT_TOKENS"),
                Long.parseLong(or(env, "LOCKS_HEARTBEAT_MS", "150")), Long.parseLong(or(env, "LOCKS_ELECTION_MIN_MS", "1000")),
                Long.parseLong(or(env, "LOCKS_ELECTION_MAX_MS", "2000")), Long.parseLong(or(env, "LOCKS_SNAPSHOT_EVERY", "10000")));
    }

    private static String need(Function<String, String> env, String name) {
        String v = env.apply(name);
        if (v == null || v.isBlank()) throw new IllegalArgumentException(name + " is not set");
        return v;
    }

    private static String or(Function<String, String> env, String name, String fallback) {
        String v = env.apply(name);
        return v == null || v.isBlank() ? fallback : v;
    }
}
