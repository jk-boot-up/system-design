package com.jkbootup.chat;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ClockConfig {
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}

@Configuration
class TokenConfig {
    @Bean
    com.jkbootup.chat.core.TokenService tokenService(ChatProperties props, Clock clock) {
        return new com.jkbootup.chat.core.TokenService(props.tokenSecret(), props.tokenTtl(), clock);
    }
}
