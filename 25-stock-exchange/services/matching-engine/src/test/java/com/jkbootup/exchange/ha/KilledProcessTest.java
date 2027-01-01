package com.jkbootup.exchange.ha;

import com.jkbootup.exchange.Config;
import com.jkbootup.exchange.core.Command;
import com.jkbootup.exchange.core.Event;
import com.jkbootup.exchange.core.Reason;
import com.jkbootup.exchange.core.Rules;
import com.jkbootup.exchange.net.ExchangeClient;
import com.jkbootup.exchange.net.Hello;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** A real process that is killed by the operating system while orders pour in: no shutdown hook, no last flush. */
class KilledProcessTest {
    @TempDir Path dir;

    /** The child: one node that always leads. */
    public static final class Child {
        public static void main(String[] a) throws Exception {
            Cluster.MemoryWitness w = new Cluster.MemoryWitness();
            if (java.nio.file.Files.exists(Path.of(a[0], "member"))) w.seat = new Witness.Seat(1, "a", false);
            ExchangeNode n = new ExchangeNode(new Config("a", Path.of(a[0]), 0, 0, "localhost", 1, Cluster.SECRET, Rules.STANDARD, 400, 800, 1 << 30, false, Config.systemClock()),
                    w.view(), () -> System.exit(3));
            Cluster.await("leads", () -> n.role() == ExchangeNode.Role.PRIMARY);
            System.out.println("PORT " + n.orderPort());
            Thread.sleep(120_000);
        }
    }

    private record Running(Process process, int port) {
        ExchangeClient login() throws IOException {
            return new ExchangeClient("localhost", port, Cluster.SECRET, new Hello(Hello.ORDERS, 1, 0, 0), 64, 5_000);
        }
    }

    private Running start() throws IOException {
        Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx256m", "-XX:+UseSerialGC", "-cp", System.getProperty("java.class.path"),
                Child.class.getName(), dir.toString()).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        BufferedReader r = p.inputReader();
        for (String line; (line = r.readLine()) != null; ) {
            if (line.startsWith("PORT ")) {
                Thread.ofVirtual().start(() -> r.lines().forEach(l -> {}));
                return new Running(p, Integer.parseInt(line.substring(5)));
            }
        }
        throw new IllegalStateException("the child ended with " + p.exitValue());
    }

    @Test
    @Timeout(120)
    void whatWasConfirmedBeforeTheKillIsKnownAfterTheRestart() throws Exception {
        Map<Integer, Long> confirmed = new HashMap<>();
        int client = 1;
        for (int round = 0; round < 3; round++) {
            Running node = start();
            try (ExchangeClient g = new ExchangeClient("localhost", node.port(), Cluster.SECRET, new Hello(Hello.GATEWAY, 0, 0, 0), 4, 5_000); ExchangeClient c = node.login()) {
                if (round == 0) {
                    try (ExchangeClient feed = new ExchangeClient("localhost", node.port(), Cluster.SECRET, new Hello(Hello.FEED, 0, 1, 0), 1, 5_000)) {
                        Cluster.fund(g, 1);
                        for (Event e = new Event(); e.eventSeq < 2; ) feed.read(e);
                    }
                }
                int first = client;
                Thread sender = Thread.ofPlatform().start(() -> {
                    try {
                        for (int i = first; ; i++) {
                            c.add(Command.order(1, i, 0, Rules.BUY, Rules.LIMIT, 9_000 + i % 500, 1));
                            if (i % 50 == 0) c.flush();
                        }
                    } catch (IOException e) {
                        // killed
                    }
                });
                Event e = new Event();
                try {
                    for (int i = 0; ; i++) {
                        if (i == 4_000) node.process().destroyForcibly();
                        c.read(e);
                        if (e.type == Event.ACCEPTED) confirmed.put(e.clientOrderId, e.orderId);
                    }
                } catch (IOException killed) {
                    sender.join();
                }
            }
            node.process().waitFor();
            client += 1_000_000;
        }
        assertThat(confirmed).hasSizeGreaterThan(11_000);
        Running node = start();
        try (ExchangeClient c = node.login()) {
            Cluster.askAll(c, confirmed.keySet().stream().map(id -> Command.order(1, id, 0, Rules.BUY, Rules.LIMIT, 9_000, 1)).toList(), e -> {
                assertThat(e.reason).isEqualTo(Reason.DUPLICATE);
                assertThat(e.orderId).isEqualTo(confirmed.get(e.clientOrderId));
            });
        } finally {
            node.process().destroyForcibly();
        }
    }
}
