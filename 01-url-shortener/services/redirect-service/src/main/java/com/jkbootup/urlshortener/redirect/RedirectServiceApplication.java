package com.jkbootup.urlshortener.redirect;

import com.jkbootup.urlshortener.redirect.config.RedirectProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(RedirectProperties.class)
public class RedirectServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(RedirectServiceApplication.class, args);
    }
}
