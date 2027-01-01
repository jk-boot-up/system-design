package com.jkbootup.cache.client;

import com.jkbootup.cache.resp.RespError;
import com.jkbootup.cache.resp.RespReader;
import com.jkbootup.cache.resp.RespWriter;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * One connection shared by many callers. A caller writes its command and gets a future; one reader thread completes the futures in
 * the order of the commands, which is the order in which the node answers.
 *
 * <p>Batching comes by itself: a caller that sees others waiting for the lock leaves the flush to them, so under load many commands
 * share one packet, and without load nothing waits.
 */
public final class NodeConnection implements AutoCloseable {
    private static final int MAX_PENDING = 10_000;

    private final Socket socket;
    private final RespWriter writer;
    private final ReentrantLock writeLock = new ReentrantLock();
    private final ConcurrentLinkedQueue<CompletableFuture<Object>> pending = new ConcurrentLinkedQueue<>();
    private final AtomicInteger pendingCount = new AtomicInteger();
    private volatile boolean closed;

    public NodeConnection(String host, int port, String password, Duration connectTimeout) throws IOException {
        socket = new Socket();
        try {
            socket.setTcpNoDelay(true);           // small commands must not wait for more bytes
            socket.connect(new InetSocketAddress(host, port), (int) connectTimeout.toMillis());
            writer = new RespWriter(socket.getOutputStream());
            RespReader reader = new RespReader(socket.getInputStream());
            if (password != null && !password.isEmpty()) {
                socket.setSoTimeout((int) connectTimeout.toMillis());      // a frozen process still accepts connections; do not wait for it
                writer.command(utf8("AUTH"), utf8(password));
                writer.flush();
                if (reader.readReply() instanceof RespError e) throw new IOException("the node refused the password: " + e.message());
                socket.setSoTimeout(0);
            }
            Thread.ofVirtual().name("cache-reader-" + host).start(() -> readLoop(reader));
        } catch (IOException | RuntimeException e) {
            socket.close();
            throw e;
        }
    }

    public static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    public CompletableFuture<Object> send(byte[]... command) {
        CompletableFuture<Object> reply = new CompletableFuture<>();
        if (closed || pendingCount.get() >= MAX_PENDING) {
            reply.completeExceptionally(new IOException(closed ? "connection closed" : "too many unanswered commands"));
            return reply;
        }
        boolean locked = false;
        try {
            // If the other side stopped reading, the writer in front of us is stuck in a full socket. Give up instead of joining it.
            locked = writeLock.tryLock(200, TimeUnit.MILLISECONDS);
            if (!locked) throw new IOException("the connection is stuck");
            pending.add(reply);
            pendingCount.incrementAndGet();
            writer.command(command);
            if (!writeLock.hasQueuedThreads()) writer.flush();
        } catch (IOException e) {
            reply.completeExceptionally(e);
            close();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            reply.completeExceptionally(e);
        } finally {
            if (locked) writeLock.unlock();
        }
        if (closed) failPending();                 // closed while we were adding: nobody else would complete this one
        return reply;
    }

    private void readLoop(RespReader reader) {
        try {
            while (true) {
                Object reply = reader.readReply();
                CompletableFuture<Object> next = pending.poll();
                if (next == null) throw new IOException("a reply without a command");
                pendingCount.decrementAndGet();
                next.complete(reply);
            }
        } catch (IOException e) {
            close();
        }
    }

    public boolean isClosed() {
        return closed;
    }

    @Override
    public void close() {
        closed = true;
        try {
            socket.close();
        } catch (IOException ignored) {
            // closing is all we wanted
        }
        failPending();
    }

    private void failPending() {
        CompletableFuture<Object> f;
        while ((f = pending.poll()) != null) {
            pendingCount.decrementAndGet();
            f.completeExceptionally(new IOException("connection closed"));
        }
    }
}
