package com.jkbootup.video;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(VideoProperties.class)
public class VideoApplication {
    public static void main(String[] args) { SpringApplication.run(VideoApplication.class, args); }
}
