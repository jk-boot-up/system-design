package com.jkbootup.objects;

import com.jkbootup.objects.core.Layout;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("objects")
public record ObjectsProperties(String nodes, String nodeToken, String keys, int dataShards, int parityShards, int stripeBytes, int smallLimit, long bufferBytes,
        Duration bufferPatience, Duration nodeTimeout, Duration hedgeAfter, Duration stragglerGrace, long maxObjectBytes, long minPartBytes, boolean maintenance,
        Duration downAfter, Duration lostAfter, Duration deleteGrace, Duration pendingTtl, Duration uploadTtl, int repairParallelism) {

    public ObjectsProperties {
        // With zero, every node would be silent "for too long" a moment after its sign of life, and the whole cluster would count as down.
        if (downAfter.toMillis() < 1000) throw new IllegalArgumentException("down-after must be at least one second");
        if (lostAfter.compareTo(downAfter) <= 0) throw new IllegalArgumentException("lost-after must be longer than down-after");
    }

    public record NodeSeed(int id, String zone, String url) {}

    public record Account(String accessKey, String secret, String owner, boolean admin) {}

    public Layout layout() { return new Layout(dataShards, parityShards, stripeBytes, smallLimit); }

    public List<NodeSeed> nodeSeeds() {
        return split(nodes).stream().map(s -> s.split("=", 3)).map(p -> new NodeSeed(Integer.parseInt(p[0]), p[1], p[2])).toList();
    }

    public Map<String, Account> accounts() {
        Map<String, Account> out = new HashMap<>();
        for (String s : split(keys)) {
            String[] p = s.split(":");
            if (p.length < 3 || p[1].length() < 16) throw new IllegalStateException("OBJECTS_KEYS needs accessKey:secret:owner with a secret of at least 16 characters");
            out.put(p[0], new Account(p[0], p[1], p[2], p.length > 3 && p[3].equals("admin")));
        }
        return Map.copyOf(out);
    }

    private static List<String> split(String s) { return s == null || s.isBlank() ? List.of() : Arrays.stream(s.split(",")).map(String::strip).toList(); }
}
