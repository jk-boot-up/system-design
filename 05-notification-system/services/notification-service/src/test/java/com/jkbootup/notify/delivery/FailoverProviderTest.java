package com.jkbootup.notify.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.notify.core.Channel;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class FailoverProviderTest {
    private static ChannelProvider provider(String name, AtomicInteger calls, RuntimeException failure) {
        return new ChannelProvider() {
            public String name() { return name; }
            public Channel channel() { return Channel.EMAIL; }
            public String send(Message m) {
                calls.incrementAndGet();
                if (failure != null) throw failure;
                return name + "-id";
            }
        };
    }

    private static final ChannelProvider.Message MSG = new ChannelProvider.Message("d1", Channel.EMAIL, "a@b.c", "s", "b");

    @Test
    void aRetryableFailureFallsThroughToTheNextProvider() {
        var a = new AtomicInteger(); var b = new AtomicInteger();
        var p = new FailoverProvider(Channel.EMAIL, List.of(provider("primary", a, new ChannelProvider.RetryableException("503")), provider("backup", b, null)));
        assertThat(p.send(MSG)).isEqualTo("backup-id");
        assertThat(a.get()).isEqualTo(1);
        assertThat(b.get()).isEqualTo(1);
    }

    @Test
    void aPermanentFailureIsNotRetriedElsewhere() {
        var a = new AtomicInteger(); var b = new AtomicInteger();
        var p = new FailoverProvider(Channel.EMAIL, List.of(provider("primary", a, new ChannelProvider.PermanentException("bad address")), provider("backup", b, null)));
        assertThatThrownBy(() -> p.send(MSG)).isInstanceOf(ChannelProvider.PermanentException.class);
        assertThat(b.get()).isZero();
    }

    @Test
    void whenEveryProviderFailsTheResultIsRetryable() {
        var p = new FailoverProvider(Channel.EMAIL, List.of(provider("a", new AtomicInteger(), new ChannelProvider.RetryableException("x")), provider("b", new AtomicInteger(), new ChannelProvider.RetryableException("y"))));
        assertThatThrownBy(() -> p.send(MSG)).isInstanceOf(ChannelProvider.RetryableException.class).hasMessageContaining("all providers");
    }
}
