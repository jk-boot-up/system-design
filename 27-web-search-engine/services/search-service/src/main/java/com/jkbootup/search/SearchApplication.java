package com.jkbootup.search;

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
    public static void main(String[] args) { SpringApplication.run(SearchApplication.class, args); }
}
