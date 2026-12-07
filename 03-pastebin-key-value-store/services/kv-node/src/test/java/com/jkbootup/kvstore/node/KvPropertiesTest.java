package com.jkbootup.kvstore.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class KvPropertiesTest {
    private static Map<String, Object> entries(String... kv) {
        Map<String, Object> m = new java.util.HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private static KvProperties props(String nodeId, Map<String, String> peers) {
        return new KvProperties(nodeId, peers, 3, 2, 2, 8, true, 2, Duration.ofMillis(500), 10, "long-enough-token");
    }

    @Test
    void aPodNameFindsItselfWhateverSeparatorTheEnvironmentVariableUsed() {
        // StatefulSet pod "kv-node-0" with peers from env vars KV_PEERS_KV_NODE_0 ... bound as the keys "kv.node.0" ...
        var p = props("kv-node-0", Map.of("kv.node.0", "http://a:8080", "kv.node.1", "http://b:8080"));
        assertThat(p.nodeId()).isEqualTo("kv-node-0");
        assertThat(p.peers()).containsOnlyKeys("kv-node-0", "kv-node-1");
    }

    @Test
    void realEnvironmentVariablesBindToTheSameIds() {
        var env = new StandardEnvironment();
        env.getPropertySources().replace("systemEnvironment", new SystemEnvironmentPropertySource("systemEnvironment", entries(
                "KV_NODE_ID", "kv-node-1", "KV_PEERS_KV_NODE_0", "http://a:8080", "KV_PEERS_KV_NODE_1", "http://b:8080",
                "KV_N", "3", "KV_R", "2", "KV_W", "2", "KV_VIRTUAL_NODES", "8", "KV_SLOPPY_QUORUM", "true", "KV_STAND_INS", "2",
                "KV_TIMEOUT", "500ms", "KV_HINT_CAPACITY", "10", "KV_INTERNAL_TOKEN", "long-enough-token")));
        ConfigurationPropertySources.attach(env);
        KvProperties bound = Binder.get(env).bind("kv", KvProperties.class).get();
        assertThat(bound.nodeId()).isEqualTo("kv-node-1");
        assertThat(bound.peers()).containsOnlyKeys("kv-node-0", "kv-node-1");
    }

    @Test
    void refusesToStartWhenTheNodeIsNotInItsOwnPeerList() {
        assertThatThrownBy(() -> props("kv-node-9", Map.of("kv-node-0", "http://a:8080"))).hasMessageContaining("one of kv.peers");
        assertThatThrownBy(() -> new KvProperties("a", Map.of("a", "http://a"), 3, 2, 2, 8, true, 2, Duration.ofMillis(500), 10, "short")).hasMessageContaining("internal-token");
    }
}
