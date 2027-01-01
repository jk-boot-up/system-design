package com.jkbootup.queue.net;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.StandardSocketOptions;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The client's end of a connection. Requests may overlap; answers come in the order of the requests. After a timeout the connection is closed,
 * because nobody knows any more which requests the server has carried out.
 */
public final class Connection implements AutoCloseable {
    private static final int MAX_ANSWER = 64 << 20;

    private final SocketChannel channel;
    private final ReentrantLock sending = new ReentrantLock();
    private final Queue<CompletableFuture<In>> waiting = new ArrayDeque<>();       // guarded by itself
    private volatile boolean closed;
    private int correlation;

    private Connection(SocketChannel channel) {
        this.channel = channel;
    }

    /**
     * @param node the broker that should answer there, or {@link Server#ANY}. An address can be old: when two brokers restart, they may come back with each other's.
     *             The wrong one would answer "I do not lead this" to everything, and the caller would stay connected to it for good.
     */
    public static Connection open(String host, int port, int node, Secrets.Role role, String secret, int timeoutMs) throws IOException {
        var ch = SocketChannel.open();
        Connection c = null;
        try {
            ch.socket().connect(new InetSocketAddress(host, port), timeoutMs);
            ch.setOption(StandardSocketOptions.TCP_NODELAY, true);
            c = new Connection(ch);
            Thread.ofVirtual().name("answers-" + host + ":" + port).start(c::receive);
            ByteBuffer sent = c.call(Api.HELLO, new Out().i16(Server.VERSION).i32(node), timeoutMs).bytes();
            byte[] nonce = new byte[sent.remaining()];
            sent.get(nonce);
            c.call(Api.AUTHENTICATE, new Out().i8(role.ordinal()).bytes(ByteBuffer.wrap(Secrets.proof(secret, role, nonce))), timeoutMs);
            return c;
        } catch (IOException | RuntimeException e) {
            if (c != null) c.close();
            Server.closeQuietly(ch);
            if (e instanceof QueueException q && q.code == ErrorCode.WRONG_NODE) throw new IOException(q.getMessage(), q);      // for the caller the same as nobody there
            throw e;
        }
    }

    public CompletableFuture<In> send(Api api, Out body) {
        var answer = new CompletableFuture<In>();
        ByteBuffer b = body.done();
        sending.lock();
        try {
            synchronized (waiting) {
                if (closed) throw new IOException("connection is closed");
                waiting.add(answer);                        // before the bytes leave: the answer can be very fast
            }
            ByteBuffer[] frame = {ByteBuffer.allocate(10).putInt(6 + b.remaining()).putShort(api.number).putInt(++correlation).flip(), b};
            while (frame[1].hasRemaining() || frame[0].hasRemaining()) channel.write(frame);
        } catch (IOException e) {
            close();
            answer.completeExceptionally(e);
        } finally {
            sending.unlock();
        }
        return answer;
    }

    /** Sends and waits. Errors from the server arrive as {@link QueueException}, all others as {@link IOException}. */
    public In call(Api api, Out body, long timeoutMs) throws IOException {
        return await(send(api, body), timeoutMs);
    }

    public In await(CompletableFuture<In> answer, long timeoutMs) throws IOException {
        try {
            return answer.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            close();
            throw new IOException("no answer within " + timeoutMs + " ms");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof QueueException q) throw q;
            throw new IOException(e.getCause().getMessage(), e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
    }

    private void receive() {
        ByteBuffer head = ByteBuffer.allocate(4);
        try {
            while (Server.readFully(channel, head.clear())) {
                int length = head.getInt(0);
                if (length < 6 || length > MAX_ANSWER) throw new IOException("an answer of " + length + " bytes");
                ByteBuffer frame = ByteBuffer.allocate(length);
                if (!Server.readFully(channel, frame)) break;
                frame.flip().getInt();
                ErrorCode code = ErrorCode.values()[frame.getShort()];
                CompletableFuture<In> next;
                synchronized (waiting) {
                    next = waiting.remove();
                }
                var in = new In(frame);
                if (code == ErrorCode.NONE) next.complete(in);
                else next.completeExceptionally(new QueueException(code, in.str()));
            }
        } catch (IOException | RuntimeException e) {
            // the waiting requests learn about it below
        } finally {
            close();
        }
    }

    public boolean isClosed() { return closed; }

    @Override
    public void close() {
        CompletableFuture<?>[] left;
        synchronized (waiting) {
            closed = true;
            left = waiting.toArray(CompletableFuture[]::new);
            waiting.clear();
        }
        Server.closeQuietly(channel);
        for (var f : left) f.completeExceptionally(new IOException("the connection was lost before the answer"));
    }
}
