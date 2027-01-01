package com.jkbootup.auction.settlement;

import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class SettlementApplication {
    /**
     * @param retryWait   time between two attempts after the provider declined
     * @param lease       how long one worker owns an attempt; must be longer than the slowest answer of the provider
     * @param maxDeclines after so many refusals the settlement is UNPAID and people take over
     */
    @ConfigurationProperties("settlement")
    public record Settings(String handoverSecret, @DefaultValue("1h") Duration retryWait, @DefaultValue("30s") Duration lease, @DefaultValue("3") int maxDeclines) { }

    public static void main(String[] args) { SpringApplication.run(SettlementApplication.class, args); }

    @Bean Clock clock() { return Clock.systemUTC(); }

    @Bean HandoverSignature handoverSignature(Settings s, Clock clock) { return new HandoverSignature(s.handoverSecret(), clock); }

    @Bean PaymentProvider paymentProvider(JdbcClient jdbc) { return new SimulatedProvider(jdbc); }
}
