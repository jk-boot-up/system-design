package com.jkbootup.locks.node;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jkbootup.locks.disk.FileRaftStorage;
import com.jkbootup.locks.raft.Entry;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

class NodeConfigTest {
    @TempDir
    Path dir;

    private static Map<String, String> env() {
        return new HashMap<>(Map.of("LOCKS_NODE_ID", "from-hostname", "HOSTNAME", "lock-node-2", "LOCKS_PEERS", "1=a:7000,2=b:7000,3=c.d.e:7001",
                "LOCKS_PEER_SECRET", "x".repeat(32), "LOCKS_CLIENT_TOKENS", "ops:operations-token-1:*"));
    }

    @Test
    void theNumberOfAPodBecomesTheNumberOfTheNode() {
        NodeConfig c = NodeConfig.from(env()::get);
        assertEquals(3, c.id());
        assertEquals("c.d.e", c.peers().get(3).getHostString());
        assertEquals(7001, c.peers().get(3).getPort());
    }

    @Test
    void withoutSecretsANodeDoesNotStart() {
        for (String name : List.of("LOCKS_PEER_SECRET", "LOCKS_CLIENT_TOKENS")) {
            Map<String, String> e = env();
            e.remove(name);
            assertTrue(assertThrows(IllegalArgumentException.class, () -> NodeConfig.from(e::get)).getMessage().contains(name));
        }
        Map<String, String> e = env();
        e.put("LOCKS_PEER_SECRET", "short");
        assertThrows(IllegalArgumentException.class, () -> NodeConfig.from(e::get));
    }

    @Test
    void aStoppedNodeCanBeInspected() {
        try (FileRaftStorage s = new FileRaftStorage(dir, n -> { })) {
            s.saveVote(4, 1);
            s.append(List.of(new Entry(1, 2, new byte[] {1}), new Entry(2, 3, new byte[] {1})));
            s.sync();
        }
        assertEquals("last-term=3 last-index=2 term=4 snapshot-index=0", NodeMain.inspect(dir));
    }
}
