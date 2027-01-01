package com.jkbootup.judge;

import com.jkbootup.judge.core.Tokens;
import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(JudgeProperties.class)
public class JudgeApplication {
    public static void main(String[] args) { SpringApplication.run(JudgeApplication.class, args); }

    @Bean Clock clock() { return Clock.systemUTC(); }
    @Bean Tokens tokens(JudgeProperties p, Clock clock) { return new Tokens(p.tokenSecret(), p.tokenTtl(), clock); }
}
