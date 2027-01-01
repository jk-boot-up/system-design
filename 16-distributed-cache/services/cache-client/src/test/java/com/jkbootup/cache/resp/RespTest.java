package com.jkbootup.cache.resp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import org.junit.jupiter.api.Test;

class RespTest {
    private static RespReader reader(String s) {
        return new RespReader(new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void commandsOfAnySizeSurviveTheTrip() throws IOException {
        Random random = new Random(1);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        RespWriter w = new RespWriter(bytes);
        byte[][][] sent = new byte[200][][];
        for (int i = 0; i < sent.length; i++) {
            sent[i] = new byte[1 + random.nextInt(4)][];
            for (int j = 0; j < sent[i].length; j++) random.nextBytes(sent[i][j] = new byte[random.nextInt(random.nextBoolean() ? 20 : 40_000)]);
            w.command(sent[i]);
        }
        w.flush();
        RespReader r = new RespReader(new ByteArrayInputStream(bytes.toByteArray()));
        for (byte[][] command : sent) assertThat(r.readCommand()).isDeepEqualTo(command);
        assertThat(r.readCommand()).isNull();
    }

    @Test
    void everyKindOfReplyIsUnderstood() throws IOException {
        RespReader r = reader("+OK\r\n-MOVED cache-2:7000 7\r\n:-2\r\n$-1\r\n*2\r\n$3\r\nHIT\r\n:5\r\n");
        assertThat(r.readReply()).isEqualTo("OK");
        assertThat(((RespError) r.readReply()).code()).isEqualTo("MOVED");
        assertThat(r.readReply()).isEqualTo(-2L);
        assertThat(r.readReply()).isNull();
        assertThat((Object[]) r.readReply()).containsExactly("HIT".getBytes(), 5L);
    }

    @Test
    void aHugeAnnouncedLengthIsRefusedBeforeMemoryIsTaken() {
        assertThatThrownBy(() -> reader("*1\r\n$2000000000\r\n").readCommand()).hasMessageContaining("out of bounds");
        assertThatThrownBy(() -> reader("*99999999\r\n").readCommand()).hasMessageContaining("out of bounds");
        assertThatThrownBy(() -> reader("*1\r\n$99999999999999999999999\r\n").readCommand()).hasMessageContaining("bad number");
    }

    @Test
    void aConnectionThatBreaksInsideACommandIsAnErrorNotAShortValue() {
        assertThatThrownBy(() -> reader("*2\r\n$3\r\nGET\r\n$5\r\nab").readCommand()).isInstanceOf(EOFException.class);
        assertThatThrownBy(() -> reader("GET k\r\n").readCommand()).hasMessageContaining("must be an array");
    }

    @Test
    void anErrorTextCannotForgeAnotherReply() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        RespWriter w = new RespWriter(bytes);
        w.error("ERR bad\r\n+OK");
        w.flush();
        RespReader r = new RespReader(new ByteArrayInputStream(bytes.toByteArray()));
        assertThat(r.readReply()).isEqualTo(new RespError("ERR bad  +OK"));
        assertThat(r.hasBuffered()).isFalse();
    }
}
