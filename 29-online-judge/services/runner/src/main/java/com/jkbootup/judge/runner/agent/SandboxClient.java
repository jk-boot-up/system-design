package com.jkbootup.judge.runner.agent;

import com.jkbootup.judge.runner.core.Language;
import com.jkbootup.judge.runner.core.Limits;
import com.jkbootup.judge.runner.core.Outcome;
import com.jkbootup.judge.runner.wire.Wire;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.SocketChannel;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One conversation with the sandbox. Closing it makes the supervisor kill and wipe everything that belongs to the submission.
 *
 * <p>Every call has a deadline. A channel on a socket file knows no timeouts, so a guard closes it when the time is over, and the waiting call ends with an exception. Without that a
 * supervisor that is alive but cannot answer would hold its agent, and the lease of its task, for ever.
 */
public class SandboxClient implements AutoCloseable {
    static final Duration ANSWER = Duration.ofSeconds(10);
    /** On top of the longest time that the supervisor allows a program: starting, killing and cleaning. */
    static final Duration AROUND_A_RUN = Duration.ofSeconds(20);
    static final Duration COMPILE = Duration.ofSeconds(20).plus(AROUND_A_RUN);

    interface Call<T> { T run() throws IOException; }

    private final SocketChannel channel;
    private final DataInputStream in;
    private final DataOutputStream out;

    protected SandboxClient(SocketChannel channel) {
        this.channel = channel;
        this.in = channel == null ? null : new DataInputStream(new BufferedInputStream(Channels.newInputStream(channel), 64 * 1024));
        this.out = channel == null ? null : new DataOutputStream(new BufferedOutputStream(Channels.newOutputStream(channel), 64 * 1024));
    }

    public static SandboxClient connect(Path socket) throws IOException { return connect(socket, ANSWER); }

    static SandboxClient connect(Path socket, Duration atMost) throws IOException {
        SocketChannel c = SocketChannel.open(StandardProtocolFamily.UNIX);
        SandboxClient client = new SandboxClient(c);
        try {
            client.within(atMost, () -> {
                c.connect(UnixDomainSocketAddress.of(socket));
                client.out.writeByte(Wire.PING);
                client.out.flush();
                if (client.in.readByte() != Wire.PING) throw new IOException("the sandbox does not answer");
                return null;
            });
            return client;
        } catch (IOException e) {
            c.close();
            throw e;
        }
    }

    public Wire.Compiled compile(Language language, byte[] source) throws IOException {
        return within(COMPILE, () -> {
            out.writeByte(Wire.COMPILE);
            Wire.text(out, language.name());
            Wire.bytes(out, source);
            out.flush();
            return Wire.compiled(in);
        });
    }

    public void load(Language language, Map<String, byte[]> files) throws IOException {
        within(ANSWER, () -> {
            out.writeByte(Wire.LOAD);
            Wire.text(out, language.name());
            Wire.files(out, files);
            out.flush();
            if (in.readByte() != Wire.LOAD) throw new IOException("the sandbox did not load the program");
            return null;
        });
    }

    public Outcome run(Limits limits, byte[] input) throws IOException {
        return within(Duration.ofMillis(limits.wallMillis()).plus(AROUND_A_RUN), () -> {
            out.writeByte(Wire.RUN);
            Wire.limits(out, limits);
            Wire.bytes(out, input);
            out.flush();
            return Wire.outcome(in);
        });
    }

    private <T> T within(Duration atMost, Call<T> call) throws IOException {
        AtomicBoolean late = new AtomicBoolean();
        Thread guard = Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(atMost);
                late.set(true);
                channel.close();
            } catch (InterruptedException inTime) {
                // The answer came first.
            } catch (IOException closing) {
                // It is closed either way.
            }
        });
        try {
            return call.run();
        } catch (IOException e) {
            throw late.get() ? new IOException("the sandbox did not answer within " + atMost.toMillis() + " ms", e) : e;
        } finally {
            guard.interrupt();
        }
    }

    @Override public void close() throws IOException { if (channel != null) channel.close(); }
}
