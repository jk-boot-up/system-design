package com.jkbootup.cache.node;

import java.security.Security;
import java.util.concurrent.CountDownLatch;

public final class NodeMain {
    private NodeMain() {
    }

    public static void main(String[] args) throws Exception {
        // A node that restarts may come back with another address behind the same name. Java would remember the old one for 30 seconds.
        Security.setProperty("networkaddress.cache.ttl", "1");
        Security.setProperty("networkaddress.cache.negative.ttl", "0");
        NodeConfig config = NodeConfig.fromEnvironment(System.getenv());
        Log.nodeName(config.id());
        CacheNode node = new CacheNode(config);
        CountDownLatch stopped = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            node.leaveAndClose();
            stopped.countDown();
        }));
        stopped.await();
    }
}
