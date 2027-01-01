package com.jkbootup.locks.net;

import com.jkbootup.locks.node.Log;
import com.jkbootup.locks.raft.Message;
import com.jkbootup.locks.raft.RaftNode;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Plain TCP between the nodes. Every node opens one connection to each other node and only sends on it; answers come back on the connection that the
 * other node opened. Raft allows messages to be lost, so a full queue or a broken connection simply drops them, and no message is ever sent twice
 * from here.
 */
public final class PeerTransport implements RaftNode.Network, AutoCloseable {
    public interface Receiver {
        void receive(int from, Message message);
    }

    private static final int QUEUE = 4096;
    private static final long SILENT_NANOS = TimeUnit.SECONDS.toNanos(3);

    private final int id;
    private final Map<Integer, InetSocketAddress> peers;
    private final byte[] secret;
    private final Receiver receiver;
    private final ServerSocket server;
    private final Map<Integer, BlockingQueue<Message>> queues = new ConcurrentHashMap<>();
    private final Map<Integer, Long> heardAt = new ConcurrentHashMap<>();
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private final AtomicLong dropped = new AtomicLong();
    private volatile boolean closed;

    public PeerTransport(int id, Map<Integer, InetSocketAddress> peers, ServerSocket server, String secret, Receiver receiver) {
        this.id = id;
        this.peers = peers;
        this.server = server;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.receiver = receiver;
        for (int p : peers.keySet()) if (p != id) queues.put(p, new ArrayBlockingQueue<>(QUEUE));
    }

    public void start() {
        Thread.ofVirtual().name("peer-accept").start(this::accept);
        queues.keySet().forEach(p -> Thread.ofVirtual().name("peer-send-" + p).start(() -> sendLoop(p)));
    }

    @Override
    public void send(int to, Message message) {
        if (!queues.get(to).offer(message)) dropped.incrementAndGet();
    }

    public long dropped() {
        return dropped.get();
    }

    // ---------------------------------------------------------------- outgoing

    private void sendLoop(int peer) {
        BlockingQueue<Message> queue = queues.get(peer);
        List<Message> batch = new ArrayList<>();
        boolean fresh = false;                      // the batch waits for a connection that was renewed on purpose
        while (!closed) {
            try (Socket socket = new Socket()) {
                open.add(socket);
                socket.setTcpNoDelay(true);
                // The address is looked up on every attempt: a restarted container may have a new one.
                InetSocketAddress a = peers.get(peer);
                socket.connect(new InetSocketAddress(a.getHostString(), a.getPort()), 500);
                DataInputStream in = new DataInputStream(socket.getInputStream());
                DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 1 << 16));
                socket.setSoTimeout(2000);
                byte[] nonce = in.readNBytes(16);
                out.writeInt(id);
                out.write(proof(nonce, id, peer));
                out.flush();
                if (!fresh) queue.clear();          // what waited while the other node was away is out of date
                long connectedAt = System.nanoTime();
                while (!closed) {
                    if (!fresh) {
                        batch.clear();
                        Message first = queue.poll(500, TimeUnit.MILLISECONDS);
                        if (first == null) continue;
                        batch.add(first);
                        queue.drainTo(batch, 256);
                    }
                    fresh = false;
                    // After a network cut TCP waits longer and longer before it tries again. A fresh connection is quicker than that.
                    // Followers have nothing to say to each other until their leader dies, so this is also the usual way of the first request for a
                    // vote. It goes along to the new connection; losing it would cost a whole election timeout.
                    long t = System.nanoTime();
                    if (t - connectedAt > SILENT_NANOS && t - heardAt.getOrDefault(peer, t - 2 * SILENT_NANOS) > SILENT_NANOS) {
                        fresh = true;
                        break;
                    }
                    for (Message m : batch) MessageCodec.write(out, m);
                    out.flush();
                }
                open.remove(socket);
            } catch (IOException e) {
                fresh = false;
                pause();
            } catch (InterruptedException e) {
                return;
            } finally {
                open.removeIf(Socket::isClosed);
            }
        }
    }

    private void pause() {
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------------------------------------------------------------- incoming

    private void accept() {
        while (!closed) {
            try {
                Socket s = server.accept();
                open.add(s);
                Thread.ofVirtual().name("peer-receive").start(() -> receiveLoop(s));
            } catch (IOException e) {
                if (!closed) pause();
            }
        }
    }

    private void receiveLoop(Socket socket) {
        try (socket) {
            socket.setTcpNoDelay(true);
            socket.setKeepAlive(true);
            socket.setSoTimeout(2000);
            byte[] nonce = new byte[16];
            new SecureRandom().nextBytes(nonce);
            socket.getOutputStream().write(nonce);
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 1 << 16));
            int from = in.readInt();
            byte[] proof = in.readNBytes(32);
            if (from == id || !peers.containsKey(from) || !MessageDigest.isEqual(proof, proof(nonce, from, id))) {
                Log.warn("a connection did not prove that it is a node of this cluster", "claims", from, "address", socket.getInetAddress());
                return;
            }
            socket.setSoTimeout(0);
            while (!closed) {
                Message m = MessageCodec.read(in);
                heardAt.put(from, System.nanoTime());
                receiver.receive(from, m);
            }
        } catch (IOException e) {
            // the other node went away; it will connect again
        } finally {
            open.remove(socket);
        }
    }

    /** Shows knowledge of the cluster's secret without sending it. Both ids are inside, so a proof for one node is useless at another. */
    private byte[] proof(byte[] nonce, int from, int to) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update(nonce);
            return mac.doFinal(ByteBuffer.allocate(8).putInt(from).putInt(to).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() throws IOException {
        closed = true;
        server.close();
        for (Socket s : open) s.close();
    }
}
