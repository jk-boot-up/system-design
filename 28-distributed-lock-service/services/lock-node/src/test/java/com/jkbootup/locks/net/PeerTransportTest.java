package com.jkbootup.locks.net;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.jkbootup.locks.node.Log;
import com.jkbootup.locks.raft.Message;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

@Timeout(60)
class PeerTransportTest {
    private static final String SECRET = "a-secret-that-only-the-nodes-know-1";

    private static InetSocketAddress at(ServerSocket s) {
        return InetSocketAddress.createUnresolved("127.0.0.1", s.getLocalPort());
    }

    /** Two followers are silent towards each other for as long as their leader lives. The first thing they then say must arrive. */
    @Test
    void theFirstMessageAfterALongSilenceArrives() throws Exception {
        Log.quiet = true;
        try (ServerSocket one = new ServerSocket(0); ServerSocket two = new ServerSocket(0)) {
            Map<Integer, InetSocketAddress> peers = Map.of(1, at(one), 2, at(two));
            BlockingQueue<Message> got = new LinkedBlockingQueue<>();
            try (PeerTransport a = new PeerTransport(1, peers, one, SECRET, (from, m) -> { });
                 PeerTransport b = new PeerTransport(2, peers, two, SECRET, (from, m) -> got.add(m))) {
                a.start();
                b.start();
                Message hello = new Message.TakeOver(1);
                while (got.poll(50, TimeUnit.MILLISECONDS) == null) a.send(2, hello);
                Thread.sleep(3_500);
                got.clear();
                Message request = new Message.VoteRequest(7, true, 1, 1);
                a.send(2, request);
                assertEquals(request, got.poll(900, TimeUnit.MILLISECONDS));
            }
        }
    }

    @Test
    void nodesWithDifferentSecretsDoNotTalk() throws IOException, InterruptedException {
        Log.quiet = true;
        try (ServerSocket one = new ServerSocket(0); ServerSocket two = new ServerSocket(0)) {
            Map<Integer, InetSocketAddress> peers = Map.of(1, at(one), 2, at(two));
            BlockingQueue<Message> got = new LinkedBlockingQueue<>();
            try (PeerTransport a = new PeerTransport(1, peers, one, SECRET, (from, m) -> { });
                 PeerTransport b = new PeerTransport(2, peers, two, SECRET.replace('a', 'b'), (from, m) -> got.add(m))) {
                a.start();
                b.start();
                for (int i = 0; i < 20; i++) {
                    a.send(2, new Message.TakeOver(1));
                    Thread.sleep(50);
                }
                assertEquals(0, got.size());
            }
        }
    }
}
