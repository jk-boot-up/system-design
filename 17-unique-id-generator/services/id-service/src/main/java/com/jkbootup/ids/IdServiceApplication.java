package com.jkbootup.ids;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class IdServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(IdServiceApplication.class, args);
    }
}
