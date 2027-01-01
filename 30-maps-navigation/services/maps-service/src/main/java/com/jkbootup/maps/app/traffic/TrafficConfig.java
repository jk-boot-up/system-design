package com.jkbootup.maps.app.traffic;

import com.jkbootup.maps.app.MapsProperties;
import com.jkbootup.maps.app.shared.Log;
import org.apache.kafka.clients.producer.Producer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.charset.StandardCharsets;

@Configuration
@ConditionalOnProperty(name = "maps.role", havingValue = "traffic")
class TrafficConfig {
    /** Closed after the workers have stopped; it waits for messages under way, at most the delivery time of 2.5 seconds. */
    @Bean(destroyMethod = "close")
    Producer<byte[], byte[]> producer(MapsProperties p) { return Log.producer(p.kafka()); }

    @Bean
    Pseudonyms pseudonyms(MapsProperties p) {
        if (p.operatorToken().isEmpty()) throw new IllegalStateException("the traffic role needs maps.operator-token: it also keys the vehicles' pseudonyms");
        return new Pseudonyms(("pseudonyms:" + p.operatorToken()).getBytes(StandardCharsets.UTF_8));
    }
}
