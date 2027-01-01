package com.jkbootup.locks.node;

import com.jkbootup.locks.disk.FileRaftStorage;

import java.io.IOException;
import java.nio.file.Path;
import java.security.Security;

public final class NodeMain {
    private NodeMain() { }

    public static void main(String[] args) throws IOException {
        if (args.length > 0 && args[0].equals("inspect")) {
            System.out.println(inspect(Path.of(args.length > 1 ? args[1] : "/data")));
            return;
        }
        // The JDK's small HTTP server closes all but 200 idle connections and lets the kernel hold small answers back; both hurt here.
        System.setProperty("sun.net.httpserver.nodelay", "true");
        System.setProperty("sun.net.httpserver.maxIdleConnections", "20000");
        // Java remembers addresses for 30 seconds. All nodes restarted at once may have swapped theirs, and nobody would find a leader that long.
        Security.setProperty("networkaddress.cache.ttl", "1");
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        NodeConfig config = NodeConfig.from(System.getenv()::get);
        Log.node(config.id());
        LockNode node = new LockNode(config, LockNode.listen(config.peerPort()), () -> Runtime.getRuntime().halt(70));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                node.close();
            } catch (IOException e) {
                Log.warn("could not stop cleanly", "cause", e);
            }
        }));
        node.start();
    }

    /** For a stopped node: how far its log goes. Of several nodes, the one with the highest last term, and then the highest last index, is ahead. */
    static String inspect(Path data) {
        try (FileRaftStorage s = new FileRaftStorage(data, n -> { })) {
            return "last-term=" + s.log().lastTerm() + " last-index=" + s.log().lastIndex() + " term=" + s.term() + " snapshot-index=" + s.snapshot().lastIndex();
        }
    }
}
