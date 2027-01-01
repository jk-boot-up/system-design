package com.jkbootup.cache.node;

import com.jkbootup.cache.node.Membership.Address;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Everything a node must be told, from environment variables. */
public record NodeConfig(String id, String host, int port, int adminPort, List<Address> voters, String password, long capacityBytes,
                         int segments, String policy, long leaseMillis, int hotKeyPerSecond, int maxConnections,
                         Membership.Settings membership) {

    public static NodeConfig fromEnvironment(Map<String, String> env) {
        String id = need(env, "NODE_ID");
        String password = need(env, "CACHE_PASSWORD");
        if (password.length() < 16) throw new IllegalArgumentException("CACHE_PASSWORD needs at least 16 characters");
        List<Address> voters = Arrays.stream(need(env, "CLUSTER_VOTERS").split(",")).map(NodeConfig::voter).toList();
        if (voters.size() % 2 == 0) throw new IllegalArgumentException("CLUSTER_VOTERS must be an odd number: a second of two adds no safety");
        return new NodeConfig(id, env.getOrDefault("NODE_HOST", id), number(env, "NODE_PORT", 7000), number(env, "ADMIN_PORT", 7100), voters,
                password, number(env, "CAPACITY_MB", 64) * 1024L * 1024, number(env, "SEGMENTS", 16), env.getOrDefault("EVICTION", "TINY_LFU"),
                number(env, "LEASE_MS", 2000), number(env, "HOT_KEY_PER_SECOND", 500), number(env, "MAX_CONNECTIONS", 1000),
                Membership.Settings.DEFAULT);
    }

    /** name@host:port, or host:port when the name is the host. */
    private static Address voter(String s) {
        int at = s.indexOf('@'), colon = s.lastIndexOf(':');
        String host = s.substring(at + 1, colon);
        return new Address(at < 0 ? host : s.substring(0, at), host, Integer.parseInt(s.substring(colon + 1)));
    }

    private static String need(Map<String, String> env, String name) {
        String v = env.get(name);
        if (v == null || v.isBlank()) throw new IllegalArgumentException(name + " is not set");
        return v;
    }

    private static int number(Map<String, String> env, String name, int otherwise) {
        String v = env.get(name);
        return v == null || v.isBlank() ? otherwise : Integer.parseInt(v.trim());
    }
}
