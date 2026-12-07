package com.jkbootup.urlshortener.clicks;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/** Same declaration as redirect-service (creating an existing topic is a no-op), so start order does not matter. */
@Configuration
class TopicConfig {
    @Bean
    NewTopic clicksTopic(@Value("${clicks.topic}") String topic, @Value("${clicks.partitions:6}") int partitions,
                         @Value("${clicks.replicas:1}") short replicas) {
        return TopicBuilder.name(topic).partitions(partitions).replicas(replicas).build();
    }
}
