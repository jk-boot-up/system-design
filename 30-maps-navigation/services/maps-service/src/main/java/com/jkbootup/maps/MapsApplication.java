package com.jkbootup.maps;

import com.jkbootup.maps.app.MapsProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/** One program, three roles, chosen by {@code maps.role}: navigation answers drivers, traffic digests positions, fleet pretends to be the drivers. */
@SpringBootApplication
@EnableConfigurationProperties(MapsProperties.class)
public class MapsApplication {
    static void main(String[] args) {
        SpringApplication.run(MapsApplication.class, args);
    }
}
