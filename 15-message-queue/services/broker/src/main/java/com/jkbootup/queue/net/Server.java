package com.jkbootup.queue.net;

import com.jkbootup.queue.log.LogSlice;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.StandardSocketOptions;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The network side of a node. Each connection has two virtual threads: one reads requests and starts them, the other writes the answers in the
 * order of the requests. A client may therefore send the next request before the last one is answered, and a produce that waits for its
 * followers does not stop the requests behind it from being appended.
 *
 * <p>Limits, because clients are not trusted: a frame has a largest size, a connection a largest number of open requests, and all frames
 * together a largest number of bytes. When a limit is reached the server stops reading, TCP fills up, and the client slows down.
 */
public final class Server implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(Server.class);
    public static final int VERSION = 1, ANY = -1;
    private static final int OPEN_REQUESTS = 64, COPY_CHUNK = 64 << 10;

    /** Handles one request. Called in the order of one connection; the answer may come later. */
    public interface Handler {
        CompletableFuture<Reply> handle(Api api, In body, Secrets.Role role);
    }

    private record Pending(int correlation, CompletableFuture<Reply> reply) {}

    private static final Pending END = new Pending(0, null);

    private final ServerSocketChannel listener;
    private final Set<SocketChannel> open = ConcurrentHashMap.newKeySet();
    private final int id;
    private final Secrets secrets;
    private final Handler handler;
    private final int maxFrame;
    private final boolean zeroCopy;
    private final int memoryUnits;                          // in KB, so that the semaphore's int is enough
    private final Semaphore memory;
    private volatile boolean closed;

    /** @param id of this node; a caller that wants another one is refused */
    public Server(int id, int port, Secrets secrets, int maxFrame, int memoryBytes, boolean zeroCopy, Handler handler) throws IOException {
        this.id = id;
        this.secrets = secrets;
        this.handler = handler;
        this.maxFrame = maxFrame;
        this.zeroCopy = zeroCopy;
        this.memoryUnits = Math.max(memoryBytes, maxFrame) / 1024 + 1;
        this.memory = new Semaphore(memoryUnits, true);
        listener = ServerSocketChannel.open();
        listener.setOption(StandardSocketOptions.SO_REUSEADDR, true);
        listener.bind(new InetSocketAddress(port));
        Thread.ofPlatform().name("accept-" + port()).start(this::accept);
    }

    public int port() {
        try {
            return ((InetSocketAddress) listener.getLocalAddress()).getPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public int connections() { return open.size(); }

    public int requestBytesHeld() { return (memoryUnits - memory.availablePermits()) * 1024; }

    private void accept() {
        while (!closed) {
            try {
                SocketChannel ch = listener.accept();
                open.add(ch);
                if (closed) ch.close();
                Thread.ofVirtual().name("read-" + ch.getRemoteAddress()).start(() -> read(ch));
            } catch (IOException e) {
                if (!closed) log.warn("accept failed: {}", e.toString());
            }
        }
    }

    private void read(SocketChannel ch) {
        BlockingQueue<Pending> answers = new ArrayBlockingQueue<>(OPEN_REQUESTS);
        Thread writer = Thread.ofVirtual().name("write").start(() -> write(ch, answers));
        try {
            ch.setOption(StandardSocketOptions.TCP_NODELAY, true);
            Secrets.Role role = null;
            byte[] nonce = null;
            ByteBuffer head = ByteBuffer.allocate(4);
            while (readFully(ch, head.clear())) {
                int length = head.getInt(0);
                if (length < 6 || length > maxFrame || role == null && length > 256)
                    throw new QueueException(ErrorCode.INVALID_REQUEST, "a frame of " + length + " bytes");
                int units = length / 1024 + 1;
                memory.acquireUninterruptibly(units);
                CompletableFuture<Reply> reply;
                int correlation;
                boolean last = false;
                try {
                    ByteBuffer frame = ByteBuffer.allocate(length);
                    if (!readFully(ch, frame)) return;
                    frame.flip();
                    short number = frame.getShort();
                    correlation = frame.getInt();
                    var in = new In(frame);
                    try {
                        Api api = Api.of(number);
                        if (api == Api.HELLO) {
                            if (in.i16() != VERSION) throw new QueueException(ErrorCode.INVALID_REQUEST, "this server speaks version " + VERSION);
                            int wanted = in.i32();
                            if (wanted != ANY && wanted != id) throw new QueueException(ErrorCode.WRONG_NODE, "this is node " + id + " and not " + wanted);
                            nonce = Secrets.nonce();
                            reply = CompletableFuture.completedFuture(Reply.of(new Out().bytes(ByteBuffer.wrap(nonce))));
                        } else if (api == Api.AUTHENTICATE) {
                            byte[] once = nonce;
                            nonce = null;                   // one proof per number
                            role = authenticate(in, once);
                            reply = CompletableFuture.completedFuture(Reply.of(new Out()));
                        } else if (role == null || api.clusterOnly && role != Secrets.Role.CLUSTER) {
                            throw new QueueException(ErrorCode.NOT_AUTHORIZED, api + " needs " + (role == null ? "a secret" : "the secret of the cluster"));
                        } else {
                            reply = start(api, in, role);
                        }
                    } catch (QueueException e) {
                        log.warn("refused {}: {}", ch, e.getMessage());
                        reply = CompletableFuture.completedFuture(Reply.error(e.code, e.getMessage()));
                        last = role == null;                // no second guess on the same connection
                    }
                } finally {
                    memory.release(units);                  // the request is in the file or done; waiting for followers needs no buffer
                }
                answers.put(new Pending(correlation, reply));
                if (last) return;
            }
        } catch (QueueException e) {
            log.warn("closing {}: {}", ch, e.getMessage()); // the stream can no longer be trusted
        } catch (IOException e) {
            log.debug("connection {} ended: {}", ch, e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (!answers.offer(END)) closeQuietly(ch);      // full: the writer notices the closed socket
            else joinQuietly(writer);
            closeQuietly(ch);
            open.remove(ch);
        }
    }

    private Secrets.Role authenticate(In in, byte[] nonce) {
        int wanted = in.i8();
        ByteBuffer sent = in.bytes();
        byte[] proof = new byte[sent.remaining()];
        sent.get(proof);
        var role = wanted == 1 ? Secrets.Role.CLUSTER : Secrets.Role.CLIENT;
        if (nonce == null || !secrets.accepts(role, nonce, proof)) throw new QueueException(ErrorCode.NOT_AUTHORIZED, "wrong secret");
        return role;
    }

    private CompletableFuture<Reply> start(Api api, In in, Secrets.Role role) {
        try {
            return handler.handle(api, in, role).exceptionally(Server::toReply);
        } catch (RuntimeException e) {
            return CompletableFuture.completedFuture(toReply(e));
        }
    }

    private static Reply toReply(Throwable t) {
        Throwable e = t instanceof java.util.concurrent.CompletionException && t.getCause() != null ? t.getCause() : t;
        if (e instanceof QueueException q) return Reply.error(q.code, q.getMessage());
        log.error("request failed", e);
        return Reply.error(ErrorCode.INTERNAL, "see the log of the broker");
    }

    private void write(SocketChannel ch, BlockingQueue<Pending> answers) {
        boolean broken = false;
        while (true) {
            Pending p;
            try {
                p = answers.poll(1, TimeUnit.SECONDS);
                if (p == null) {
                    if (!ch.isOpen()) return;
                    continue;
                }
            } catch (InterruptedException e) {
                return;
            }
            if (p == END) return;
            Reply reply = p.reply.join();
            try {
                if (!broken) send(ch, p.correlation, reply);
            } catch (IOException e) {
                broken = true;                              // go on, to release the files of the answers that are left
                closeQuietly(ch);
            } finally {
                reply.release();
            }
        }
    }

    private void send(SocketChannel ch, int correlation, Reply reply) throws IOException {
        ByteBuffer head = ByteBuffer.allocate(10).putInt(6 + reply.length()).putInt(correlation).putShort((short) reply.error().ordinal()).flip();
        for (Object part : reply.parts()) {
            if (part instanceof LogSlice slice) {
                if (head != null) writeFully(ch, head);
                head = null;
                transfer(ch, slice);
            } else if (head != null) {
                writeFully(ch, head, (ByteBuffer) part);    // header and body in one packet
                head = null;
            } else {
                writeFully(ch, (ByteBuffer) part);
            }
        }
        if (head != null) writeFully(ch, head);
    }

    /**
     * Sends a file region. With zero-copy the kernel moves the pages from the page cache to the socket itself. When the socket is full the
     * call can return zero; then a small ordinary write takes over, because that one waits properly.
     */
    private void transfer(SocketChannel ch, LogSlice slice) throws IOException {
        long position = slice.position(), end = position + slice.length();
        ByteBuffer copy = null;
        while (position < end) {
            long n = zeroCopy ? slice.channel().transferTo(position, end - position, ch) : 0;
            if (n <= 0) {
                if (copy == null) copy = ByteBuffer.allocate((int) Math.min(COPY_CHUNK, end - position));
                copy.clear().limit((int) Math.min(copy.capacity(), end - position));
                n = slice.channel().read(copy, position);
                if (n <= 0) throw new IOException("the file ends before the slice");      // cut off after a change of leader
                writeFully(ch, copy.flip());
            }
            position += n;
        }
    }

    private static void writeFully(SocketChannel ch, ByteBuffer... buffers) throws IOException {
        long left = 0;
        for (ByteBuffer b : buffers) left += b.remaining();
        while (left > 0) left -= ch.write(buffers);
    }

    static boolean readFully(SocketChannel ch, ByteBuffer into) throws IOException {
        while (into.hasRemaining()) if (ch.read(into) < 0) return false;
        return true;
    }

    private static void joinQuietly(Thread t) {
        try {
            t.join(java.time.Duration.ofSeconds(30));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static void closeQuietly(java.nio.channels.Channel c) {
        try {
            c.close();
        } catch (IOException e) {
            log.debug("close: {}", e.toString());
        }
    }

    @Override
    public void close() {
        closed = true;
        closeQuietly(listener);
        open.forEach(Server::closeQuietly);
    }
}
