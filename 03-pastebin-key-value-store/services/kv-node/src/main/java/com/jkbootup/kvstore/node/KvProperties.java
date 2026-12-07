package com.jkbootup.kvstore.node;

import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code peers}: every node of the cluster including this one, id to base URL (static membership: changing it needs a rolling restart).
 * {@code internalToken}: shared secret on node-to-node calls; the network policy is the first defence, this is the second.
 */
@ConfigurationProperties("kv")
public record KvProperties(String nodeId, Map<String, String> peers, int n, int r, int w, int virtualNodes, boolean sloppyQuorum,
                           int standIns, Duration timeout, int hintCapacity, String internalToken) {
    public KvProperties {
        if (peers == null || nodeId == null) throw new IllegalArgumentException("kv.node-id and kv.peers are required");
        nodeId = normalise(nodeId);
        Map<String, String> normalised = new java.util.LinkedHashMap<>();
        peers.forEach((id, url) -> normalised.put(normalise(id), url));
        peers = Map.copyOf(normalised);
        if (!peers.containsKey(nodeId)) throw new IllegalArgumentException("kv.node-id must be one of kv.peers");
        if (internalToken == null || internalToken.length() < 8) throw new IllegalArgumentException("kv.internal-token is required (8+ characters)");
    }

    /**
     * Node ids come from pod names (kv-node-0) and from environment variables, where Spring binds KV_PEERS_KV_NODE_0 as the key
     * "kv.node.0". Dots, underscores and dashes are therefore the same character in an id, and case does not matter.
     */
    public static String normalise(String id) {
        return id.toLowerCase(java.util.Locale.ROOT).replaceAll("[._]", "-");
    }
}
