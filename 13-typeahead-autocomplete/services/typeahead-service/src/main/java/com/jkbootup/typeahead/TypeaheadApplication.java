package com.jkbootup.typeahead;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(TypeaheadProperties.class)
public class TypeaheadApplication {
    public static void main(String[] args) {
        SpringApplication.run(TypeaheadApplication.class, args);
    }
}
