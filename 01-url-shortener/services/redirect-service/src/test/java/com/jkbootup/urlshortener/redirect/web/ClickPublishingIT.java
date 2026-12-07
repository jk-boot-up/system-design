package com.jkbootup.urlshortener.redirect.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** A served redirect produces exactly one click event on Kafka; 404s and 410s produce none. Run with -PwithContainers. */
@Tag("containers")
@SpringBootTest(properties = "redirect.l1-ttl=1ms")
@AutoConfigureMockMvc
class ClickPublishingIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:19-alpine");
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.0");

    static {
        POSTGRES.start();
        REDIS.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        r.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @BeforeAll
    static void schemaAndLink() throws Exception {
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var st = c.createStatement()) {
            st.execute(java.nio.file.Files.readString(java.nio.file.Path.of("src/test/resources/links-contract.sql")));
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO links (key, target, redirect_code, delete_token_hash, created_at) VALUES ('clicky1','https://example.com/c',302,?,now())")) {
                ps.setString(1, "0".repeat(64));
                ps.executeUpdate();
            }
        }
    }

    @Autowired MockMvc mvc;

    @Test
    void aServedRedirectPublishesOneEventAndMissesPublishNone() throws Exception {
        mvc.perform(get("/clicky1").header("User-Agent", "Mozilla/5.0")).andExpect(status().isFound());
        mvc.perform(get("/nothere1")).andExpect(status().isNotFound());

        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "it");
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        try (var consumer = new KafkaConsumer<String, String>(p)) {
            consumer.subscribe(List.of("url-shortener.clicks"));
            var values = new java.util.ArrayList<String>();
            long deadline = System.currentTimeMillis() + 20_000;
            while (values.isEmpty() && System.currentTimeMillis() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(r -> values.add(r.key() + " " + r.value()));
            }
            assertThat(values).hasSize(1);
            assertThat(values.get(0)).startsWith("clicky1 {\"key\":\"clicky1\",\"ts\":").endsWith(",\"client\":\"browser\"}");
        }
    }
}
