package com.jkbootup.ids;

import com.jkbootup.ids.core.PublicCode;
import com.jkbootup.ids.core.RangeSource;
import com.jkbootup.ids.core.SnowflakeGenerator;
import com.jkbootup.ids.core.UuidV7Generator;
import com.jkbootup.ids.lease.LeaseKeeper;
import com.jkbootup.ids.lease.LeaseRunner;
import com.jkbootup.ids.lease.LeaseStore;
import com.jkbootup.ids.lease.PostgresLeaseStore;
import com.jkbootup.ids.series.NumberSeries;
import com.jkbootup.ids.series.PostgresSeriesStore;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration(proxyBeanMethods = false)
public class Config {
    @Bean
    LabClock clock() {
        return new LabClock();
    }

    @Bean
    SnowflakeGenerator snowflake(LabClock clock, IdProperties p) {
        return new SnowflakeGenerator(clock, p.drift().toMillis(), p.maxWait().toMillis());
    }

    @Bean
    UuidV7Generator uuidV7(LabClock clock) {
        return new UuidV7Generator(clock, new SecureRandom());
    }

    @Bean
    PostgresLeaseStore leaseStore(JdbcClient jdbc) {
        return new PostgresLeaseStore(jdbc);
    }

    @Bean
    LeaseKeeper leaseKeeper(LeaseStore store, SnowflakeGenerator generator, LabClock clock, IdProperties p) {
        String owner = Optional.ofNullable(System.getenv("HOSTNAME")).orElse("local") + "/" + UUID.randomUUID().toString().substring(0, 8);
        return new LeaseKeeper(store, generator, clock, owner, p.lease().toMillis());
    }

    @Bean
    LeaseRunner leaseRunner(LeaseKeeper keeper, IdProperties p, MeterRegistry meters, LabClock clock, SnowflakeGenerator generator) {
        Gauge.builder("ids.window.remaining.ms", () -> generator.window() == null ? 0 : generator.window().until() - clock.millis())
                .description("Identifier time that is reserved and not used yet").register(meters);
        Gauge.builder("ids.clock.offset.ms", keeper::clockOffsetMs).description("Clock of this node minus clock of the database").register(meters);
        Gauge.builder("ids.worker", () -> generator.window() == null ? -1 : generator.window().worker()).description("Worker number").register(meters);
        return new LeaseRunner(keeper, p.renewEvery(), meters);
    }

    @Bean
    PostgresSeriesStore seriesStore(JdbcClient jdbc) {
        return new PostgresSeriesStore(jdbc);
    }

    @Bean(destroyMethod = "close")
    NumberSeries numberSeries(RangeSource source, LabClock clock, IdProperties p, MeterRegistry meters) {
        return new NumberSeries(source, clock, p, meters);
    }

    @Bean
    Codes codes(IdProperties p) {
        if (p.codeKeys() == null || p.codeKeys().isBlank()) return new Codes(Optional.empty());
        Map<Character, byte[]> keys = new TreeMap<>();
        for (String part : p.codeKeys().split(",")) {
            int eq = part.indexOf('=');
            if (eq != 1) throw new IllegalArgumentException("ids.code-keys has the form A=<secret>,B=<secret>");     // never print the value
            keys.put(part.charAt(0), part.substring(2).getBytes(StandardCharsets.UTF_8));
        }
        return new Codes(Optional.of(new PublicCode(keys)));
    }

    /** Public codes exist only where a key is configured: a built-in default key would hide nothing. */
    public record Codes(Optional<PublicCode> code) {}
}
