package com.jkbootup.judge.runner.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.judge.runner.wire.Wire;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** A supervisor that is there but silent must cost the agent seconds and not its life. */
@Timeout(10)
class SandboxClientTest {
    Path folder, socket;
    ServerSocketChannel server;

    @BeforeEach void listen() throws IOException {
        folder = Files.createTempDirectory(Path.of("/tmp"), "oj");       // short: a socket path has room for about a hundred characters
        socket = folder.resolve("s");
        server = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(UnixDomainSocketAddress.of(socket));
    }

    @AfterEach void clean() throws IOException {
        server.close();
        Files.deleteIfExists(socket);
        Files.delete(folder);
    }

    @Test void nobodyAnswersTheDoor() {
        long start = System.nanoTime();
        assertThatThrownBy(() -> SandboxClient.connect(socket, Duration.ofMillis(300))).isInstanceOf(IOException.class).hasMessageContaining("did not answer within 300 ms");
        assertThat((System.nanoTime() - start) / 1_000_000).isBetween(250L, 5000L);
    }

    @Test void anAnswerInTimeIsNotDisturbed() throws Exception {
        Thread.ofVirtual().start(() -> {
            try (var peer = server.accept()) {
                peer.read(ByteBuffer.allocate(1));
                peer.write(ByteBuffer.wrap(new byte[] {Wire.PING}));
                Thread.sleep(1000);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        try (SandboxClient c = SandboxClient.connect(socket, Duration.ofSeconds(5))) { assertThat(c).isNotNull(); }
    }

    @Test void noSocketFileIsAnErrorAtOnce() {
        assertThatThrownBy(() -> SandboxClient.connect(folder.resolve("nothing"))).isInstanceOf(IOException.class).hasMessageNotContaining("within");
    }
}
