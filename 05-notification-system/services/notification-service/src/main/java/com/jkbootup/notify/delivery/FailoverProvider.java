package com.jkbootup.notify.delivery;

import com.jkbootup.notify.core.Channel;
import java.util.List;

/** Tries providers in order. A retryable failure moves on to the next provider; a permanent failure (bad address) stops at once, since another provider would say the same. */
public final class FailoverProvider implements ChannelProvider {
    private final Channel channel;
    private final List<ChannelProvider> providers;

    public FailoverProvider(Channel channel, List<ChannelProvider> providers) {
        if (providers.isEmpty()) throw new IllegalArgumentException("no provider for " + channel);
        this.channel = channel;
        this.providers = providers;
    }

    @Override public String name() { return "failover(" + String.join(",", providers.stream().map(ChannelProvider::name).toList()) + ")"; }

    @Override public Channel channel() { return channel; }

    @Override
    public String send(Message message) {
        RetryableException last = null;
        for (ChannelProvider p : providers) {
            try {
                return p.send(message);
            } catch (RetryableException e) {
                last = e;
            }
        }
        throw new RetryableException("all providers for " + channel + " failed: " + last.getMessage(), last);
    }
}
