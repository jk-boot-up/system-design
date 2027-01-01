package com.jkbootup.objects;

import com.jkbootup.objects.core.MemoryBudget;
import com.jkbootup.objects.nodes.HttpShardStore;
import com.jkbootup.objects.nodes.ShardStore;
import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class GatewayApplication {
    public static void main(String[] args) { SpringApplication.run(GatewayApplication.class, args); }

    @Bean
    Clock clock() { return Clock.systemUTC(); }

    @Bean
    ShardStore shardStore(ObjectsProperties p) { return new HttpShardStore(p.nodeToken(), p.nodeTimeout()); }

    @Bean
    MemoryBudget memoryBudget(ObjectsProperties p) { return new MemoryBudget(p.bufferBytes(), p.bufferPatience()); }
}
