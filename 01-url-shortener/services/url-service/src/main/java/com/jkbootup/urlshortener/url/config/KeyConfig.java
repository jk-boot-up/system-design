package com.jkbootup.urlshortener.url.config;

import com.jkbootup.urlshortener.url.key.BlockAllocator;
import com.jkbootup.urlshortener.url.key.KeyScrambler;
import com.jkbootup.urlshortener.url.link.UrlNormalizer;
import java.time.Clock;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration
class KeyConfig {
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    KeyScrambler keyScrambler() {
        return new KeyScrambler();
    }

    @Bean
    UrlNormalizer urlNormalizer(ShortenerProperties props) {
        return new UrlNormalizer(props.ownHosts());
    }

    @Bean
    BlockAllocator blockAllocator(JdbcClient jdbc, ShortenerProperties props) {
        return new BlockAllocator(() -> jdbc.sql("select nextval('key_block_seq')").query(Long.class).single(), props.keyBlockSize());
    }

    /** Refuse to start if the sequence step and the configured block size differ: ids would overlap between instances. */
    @Bean
    ApplicationRunner sequenceMatchesBlockSize(JdbcClient jdbc, ShortenerProperties props) {
        return args -> {
            long step = jdbc.sql("select increment_by from pg_sequences where sequencename = 'key_block_seq'").query(Long.class).single();
            if (step != props.keyBlockSize()) {
                throw new IllegalStateException("key_block_seq increments by " + step + " but shortener.key-block-size is " + props.keyBlockSize());
            }
        };
    }
}
