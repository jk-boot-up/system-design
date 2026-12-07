package com.jkbootup.kvstore.node;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(KvProperties.class)
public class KvNodeApplication {
    public static void main(String[] args) {
        SpringApplication.run(KvNodeApplication.class, args);
    }
}
