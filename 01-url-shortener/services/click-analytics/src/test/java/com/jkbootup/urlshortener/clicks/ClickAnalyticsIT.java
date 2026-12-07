package com.jkbootup.urlshortener.clicks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Kafka and PostgreSQL through Testcontainers. Run with -PwithContainers. */
@Tag("containers")
@SpringBootTest
@AutoConfigureMockMvc
class ClickAnalyticsIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:19-alpine");
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.0");

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired MockMvc mvc;

    private static String event(String key, long ts) {
        return "{\"key\":\"" + key + "\",\"ts\":" + ts + ",\"client\":\"browser\"}";
    }

    @Test
    void eventsOnKafkaBecomeDailyCountsAndMalformedOnesAreSkipped() throws Exception {
        long now = System.currentTimeMillis();
        long yesterday = now - 86_400_000L;
        try (var producer = new KafkaProducer<String, String>(Map.<String, Object>of(
                "bootstrap.servers", KAFKA.getBootstrapServers(), "key.serializer", StringSerializer.class.getName(),
                "value.serializer", StringSerializer.class.getName()))) {
            for (int i = 0; i < 5; i++) producer.send(new ProducerRecord<>("url-shortener.clicks", "stat001", event("stat001", now)));
            for (int i = 0; i < 2; i++) producer.send(new ProducerRecord<>("url-shortener.clicks", "stat001", event("stat001", yesterday)));
            producer.send(new ProducerRecord<>("url-shortener.clicks", "x", "this is not json"));
            producer.send(new ProducerRecord<>("url-shortener.clicks", "x", "{\"key\":\"bad key\",\"ts\":1,\"client\":\"x\"}"));
            producer.send(new ProducerRecord<>("url-shortener.clicks", "other01", event("other01", now)));
            producer.flush();
        }

        long deadline = System.currentTimeMillis() + 30_000;
        String body = "";
        while (System.currentTimeMillis() < deadline) {
            body = mvc.perform(get("/api/v1/links/stat001/stats")).andReturn().getResponse().getContentAsString();
            if (body.contains("\"total\":7")) break;
            Thread.sleep(300);
        }
        assertThat(body).contains("\"total\":7");
        mvc.perform(get("/api/v1/links/stat001/stats?days=1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(7))                       // total counts all days
                .andExpect(jsonPath("$.daily.length()").value(1))               // the window is just today
                .andExpect(jsonPath("$.daily[0].clicks").value(5));
        mvc.perform(get("/api/v1/links/other01/stats")).andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void unknownLinksHaveZeroClicksAndBadInputIsRejected() throws Exception {
        mvc.perform(get("/api/v1/links/never000/stats")).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.daily.length()").value(0));
        mvc.perform(get("/api/v1/links/ab/stats")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/links/never000/stats?days=0")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_DAYS"));
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
