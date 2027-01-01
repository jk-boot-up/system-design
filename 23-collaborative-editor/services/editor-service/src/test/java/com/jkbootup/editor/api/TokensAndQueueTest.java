package com.jkbootup.editor.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class TokensAndQueueTest {
    private long now = 1_000;
    private final Tokens tokens = new Tokens("a secret of at least thirty-two characters", 60_000, () -> now);

    @Test
    void aTokenNamesItsUserUntilItExpires() {
        String t = tokens.issue("Ada L.");
        assertThat(tokens.user(t)).contains("Ada L.");
        now += 60_000;
        assertThat(tokens.user(t)).isEmpty();
    }

    @Test
    void aChangedTokenIsWorthNothing() {
        String t = tokens.issue("ada");
        String other = new Tokens("another secret of thirty-two characters!!", 60_000, () -> now).issue("ada");
        assertThat(tokens.user(other)).isEmpty();
        assertThat(tokens.user(tokens.issue("eve").split("\\.")[0] + "." + t.split("\\.")[1])).isEmpty();
        for (String s : new String[] {null, "", ".", "a.b", "%%%.%%%"}) assertThat(tokens.user(s)).isEmpty();
        assertThatThrownBy(() -> new Tokens("short", 1, () -> 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void whoReadsTooSlowlyIsNoticedByMessagesAndBySize() {
        OutboundQueue byCount = new OutboundQueue(3, 1_000);
        for (int i = 0; i < 3; i++) assertThat(byCount.offer("m")).isTrue();
        assertThat(byCount.offer("m")).isFalse();
        OutboundQueue bySize = new OutboundQueue(100, 10);
        assertThat(bySize.offer("a large document")).isTrue();
        assertThat(bySize.offer("x")).isFalse();
    }

    @Test
    void closingWakesTheWriterAndDropsWhatWaits() throws Exception {
        OutboundQueue q = new OutboundQueue(3, 1_000);
        q.offer("one");
        assertThat(q.take()).isEqualTo("one");
        CompletableFuture<String> waiting = CompletableFuture.supplyAsync(() -> {
            try {
                return q.take();
            } catch (InterruptedException e) {
                return "interrupted";
            }
        });
        q.close();
        assertThat(waiting.get(5, TimeUnit.SECONDS)).isNull();
        assertThat(q.offer("late")).isTrue();
        assertThat(q.size()).isZero();
    }
}
