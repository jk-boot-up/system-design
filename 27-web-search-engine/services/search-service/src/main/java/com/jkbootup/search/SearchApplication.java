package com.jkbootup.search;

import java.security.Security;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * One program, three roles, chosen by {@code SEARCH_ROLE}: {@code leaf} keeps one copy of one shard, {@code root} takes queries and asks the leaves,
 * {@code builder} fills the page log and computes the ranks, then ends.
 */
@SpringBootApplication
@EnableConfigurationProperties(SearchProperties.class)
public class SearchApplication {
    public static void main(String[] args) {
        // Java would remember an address for 30 seconds and a failed question for 10. A leaf that restarts usually has a new address at once.
        Security.setProperty("networkaddress.cache.ttl", "5");
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        SpringApplication.run(SearchApplication.class, args);
    }
}
