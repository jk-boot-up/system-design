package com.jkbootup.ratelimiter;

import com.jkbootup.ratelimiter.config.RateLimitProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(RateLimitProperties.class)
public class RateLimitServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(RateLimitServiceApplication.class, args);
    }
}
