package com.jkbootup.chat.realtime;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/** Kept apart from WebSocketConfig: that class needs the Hub, the Hub needs the fan-out, and the fan-out needs this container. */
@Configuration
class RedisConfig {
    @Bean
    RedisMessageListenerContainer redisMessageListenerContainer(RedisConnectionFactory factory) {
        var c = new RedisMessageListenerContainer();
        c.setConnectionFactory(factory);
        return c;
    }
}
