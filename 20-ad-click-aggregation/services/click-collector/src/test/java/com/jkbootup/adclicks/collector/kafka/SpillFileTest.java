package com.jkbootup.adclicks.collector.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SpillFileTest {
    @TempDir
    Path dir;

    private static byte[] click(int i) {
        return ("{\"clickId\":\"c" + i + "\"}").getBytes();
    }

    @Test
    void everythingThatWasKeptIsSentAndThenForgotten() throws Exception {
        SpillFile f = new SpillFile(dir);
        for (int i = 0; i < 1_200; i++) f.add(click(i));
        assertThat(f.waiting()).isEqualTo(1_200);
        List<Integer> sizes = new ArrayList<>();
        f.drain(batch -> sizes.add(batch.size()));
        assertThat(sizes).containsExactly(500, 500, 200);
        assertThat(f.waiting()).isZero();
        try (var files = Files.list(dir)) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void whenSendingFailsNothingIsForgotten() {
        SpillFile f = new SpillFile(dir);
        for (int i = 0; i < 600; i++) f.add(click(i));
        int[] calls = {0};
        f.drain(_ -> ++calls[0] < 2);                       // the second batch fails
        assertThat(f.waiting()).isEqualTo(600);
        List<String> again = new ArrayList<>();
        f.drain(batch -> {
            batch.forEach(b -> again.add(new String(b)));
            return true;
        });
        assertThat(again).as("the first batch is sent twice; the aggregator drops the copies").hasSize(600);
    }

    @Test
    void aNewProcessFindsWhatTheOldOneLeftAndSkipsALineThatWasCutOff() throws Exception {
        new SpillFile(dir).add(click(1));
        Files.writeString(dir.resolve("clicks.jsonl"), "{\"clickId\":\"c2", StandardOpenOption.APPEND);
        SpillFile next = new SpillFile(dir);
        assertThat(next.waiting()).isEqualTo(2);
        List<String> sent = new ArrayList<>();
        next.drain(batch -> {
            batch.forEach(b -> sent.add(new String(b)));
            return true;
        });
        assertThat(sent).containsExactly("{\"clickId\":\"c1\"}");
    }

    @Test
    void clicksThatArriveWhileSendingGoToANewFile() {
        SpillFile f = new SpillFile(dir);
        f.add(click(1));
        f.drain(_ -> {
            f.add(click(2));
            return true;
        });
        assertThat(f.waiting()).isEqualTo(1);
    }
}
