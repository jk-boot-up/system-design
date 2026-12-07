package com.jkbootup.pastebin;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(PasteProperties.class)
public class PasteServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(PasteServiceApplication.class, args);
    }
}
