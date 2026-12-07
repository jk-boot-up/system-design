package com.jkbootup.chat.realtime;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;

/** Redis pub/sub implementation: channel {@code chat:user:{id}}. Pub/sub is fire-and-forget; missed events are repaired by the sync API (ADR 0002). */
@Component
class RedisFanout implements Fanout {
    private static final Logger log = LoggerFactory.getLogger(RedisFanout.class);

    private final StringRedisTemplate redis;
    private final RedisMessageListenerContainer container;
    private final Hub hub;
    private final ConcurrentHashMap<String, MessageListener> listeners = new ConcurrentHashMap<>();

    RedisFanout(StringRedisTemplate redis, RedisMessageListenerContainer container, @Lazy Hub hub) {
        this.redis = redis;
        this.container = container;
        this.hub = hub;
    }

    private static String channel(String userId) { return "chat:user:" + userId; }

    @Override
    public void publish(String userId, String payload) {
        try {
            redis.convertAndSend(channel(userId), payload);
        } catch (RuntimeException e) {
            log.warn("could not publish to {}: {}", userId, e.toString());        // the message is stored; the recipient syncs when it can
        }
    }

    @Override
    public void subscribe(String userId) {
        listeners.computeIfAbsent(userId, u -> {
            MessageListener l = (Message m, byte[] pattern) -> hub.deliverLocal(u, new String(m.getBody(), StandardCharsets.UTF_8));
            container.addMessageListener(l, new ChannelTopic(channel(u)));
            return l;
        });
    }

    @Override
    public void unsubscribe(String userId) {
        MessageListener l = listeners.remove(userId);
        if (l != null) container.removeMessageListener(l, new ChannelTopic(channel(userId)));
    }
}
