package com.jkbootup.queue.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ServerTest {
    private static final Secrets SECRETS = new Secrets("the-secret-of-the-clients", "the-secret-of-the-cluster");
    private final List<Integer> started = new CopyOnWriteArrayList<>();
    private Server server;

    /** Echoes a number; a negative one is answered late. */
    @BeforeEach
    void start() throws IOException {
        Executor late = CompletableFuture.delayedExecutor(100, TimeUnit.MILLISECONDS);
        server = new Server(7, 0, SECRETS, 1 << 16, 1 << 20, true, (api, in, role) -> {
            int n = in.i32();
            started.add(n);
            var answer = Reply.of(new Out().i32(n));
            return n < 0 ? CompletableFuture.supplyAsync(() -> answer, late) : CompletableFuture.completedFuture(answer);
        });
    }

    @AfterEach
    void stop() { server.close(); }

    private Connection connect(Secrets.Role role, String secret) throws IOException { return Connection.open("localhost", server.port(), Server.ANY, role, secret, 2000); }

    @Test
    void answersComeInTheOrderOfTheRequestsAndASlowOneDoesNotStopTheNextFromStarting() throws Exception {
        try (var c = connect(Secrets.Role.CLIENT, SECRETS.client())) {
            var answers = new ArrayList<CompletableFuture<In>>();
            for (int n : new int[]{-1, 2, 3}) answers.add(c.send(Api.METADATA, new Out().i32(n)));
            Thread.sleep(50);
            assertEquals(List.of(-1, 2, 3), started);
            assertTrue(!answers.get(1).isDone(), "2 is ready, but its turn comes after -1");
            assertEquals(-1, answers.get(0).get().i32());
            assertEquals(2, answers.get(1).get().i32());
            assertEquals(3, answers.get(2).get().i32());
        }
    }

    @Test
    void whoWantsAnotherBrokerIsToldSoAndNotServed() throws Exception {
        Connection.open("localhost", server.port(), 7, Secrets.Role.CLIENT, SECRETS.client(), 2000).close();
        var e = assertThrows(IOException.class, () -> Connection.open("localhost", server.port(), 8, Secrets.Role.CLIENT, SECRETS.client(), 2000));
        assertTrue(e.getMessage().contains("this is node 7 and not 8"), e.getMessage());
    }

    @Test
    void aWrongSecretIsRefused() {
        assertEquals(ErrorCode.NOT_AUTHORIZED, assertThrows(QueueException.class, () -> connect(Secrets.Role.CLIENT, "a guess that is long enough")).code);
        assertEquals(ErrorCode.NOT_AUTHORIZED, assertThrows(QueueException.class, () -> connect(Secrets.Role.CLUSTER, SECRETS.client())).code, "a client cannot call itself a broker");
    }

    @Test
    void aClientMayNotUseRequestsOfTheCluster() throws IOException {
        try (var c = connect(Secrets.Role.CLIENT, SECRETS.client())) {
            assertEquals(ErrorCode.NOT_AUTHORIZED, assertThrows(QueueException.class, () -> c.call(Api.REPLICA_FETCH, new Out().i32(1), 1000)).code);
            assertEquals(7, c.call(Api.METADATA, new Out().i32(7), 1000).i32(), "the connection stays usable");
        }
        assertEquals(List.of(7), started);
    }

    @Test
    void nothingIsAnsweredBeforeTheProof() throws IOException {
        try (var s = new Socket("localhost", server.port())) {
            s.getOutputStream().write(ByteBuffer.allocate(14).putInt(10).putShort(Api.METADATA.number).putInt(1).putInt(5).array());
            byte[] answer = s.getInputStream().readAllBytes();              // ends, because the server hangs up
            assertEquals(ErrorCode.NOT_AUTHORIZED.ordinal(), ByteBuffer.wrap(answer).getShort(8));
        }
        assertTrue(started.isEmpty());
    }

    @Test
    void garbageAndGiantFramesEndTheConnectionAndNothingElse() throws IOException {
        var random = new Random(5);
        for (int i = 0; i < 200; i++) try (var s = new Socket("localhost", server.port())) {
            byte[] junk = new byte[1 + random.nextInt(300)];
            random.nextBytes(junk);
            s.getOutputStream().write(junk);
            if (i % 2 == 0) s.getOutputStream().write(ByteBuffer.allocate(4).putInt(Integer.MAX_VALUE).array());
        } catch (IOException e) {
            // the server was faster in closing it
        }
        try (var c = connect(Secrets.Role.CLIENT, SECRETS.client())) {
            assertEquals(1, c.call(Api.METADATA, new Out().i32(1), 1000).i32());
            assertThrows(IOException.class, () -> c.call(Api.METADATA, new Out().bytes(ByteBuffer.allocate(70_000)), 1000));
        }
        assertEquals(0, server.requestBytesHeld(), "every byte was given back");
    }

    @Test
    void lengthsAreCheckedBeforeMemoryIsTaken() {
        assertEquals(ErrorCode.INVALID_REQUEST, assertThrows(QueueException.class, () -> new In(new Out().i32(Integer.MAX_VALUE).done()).bytes()).code);
        assertThrows(QueueException.class, () -> new In(new Out().i32(1_000_000).i8(1).done()).list(In::i8));
        assertThrows(QueueException.class, () -> new In(new Out().i16(9).done()).str());
        assertThrows(QueueException.class, () -> new In(ByteBuffer.allocate(3)).i32());
    }
}
