package com.jkbootup.ratelimiter.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;

/** Real Redis. Run with: ./gradlew test -PwithContainers */
@Tag("containers")
@SpringBootTest
@org.springframework.test.context.ActiveProfiles("test")
@AutoConfigureMockMvc
class DecisionApiIT {
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

    static {
        REDIS.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired MockMvc mvc;

    private ResultActions decide(String rule, String key, Integer cost) throws Exception {
        String body = "{\"rule\":\"" + rule + "\",\"key\":\"" + key + "\"" + (cost == null ? "" : ",\"cost\":" + cost) + "}";
        return mvc.perform(post("/api/v1/decisions").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    @Test
    void anAllowedDecisionCarriesTheRateLimitHeaders() throws Exception {
        decide("expensive", key(), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(true))
                .andExpect(jsonPath("$.limit").value(10))
                .andExpect(jsonPath("$.remaining").value(19))
                .andExpect(jsonPath("$.degraded").value(false))
                .andExpect(header().string("RateLimit-Limit", "10"))
                .andExpect(header().string("RateLimit-Remaining", "19"))
                .andExpect(header().string("RateLimit-Policy", "\"expensive\";q=10;w=1"))
                .andExpect(header().string("RateLimit", "\"expensive\";r=19;t=1"))
                .andExpect(header().doesNotExist("Retry-After"))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void aDeniedDecisionIs429WithRetryAfterAndAProblemBody() throws Exception {
        String k = key();
        for (int i = 0; i < 3; i++) decide("slow", k, null).andExpect(status().isOk());
        decide("slow", k, null).andExpect(status().isTooManyRequests())
                .andExpect(header().string("Content-Type", "application/problem+json"))
                .andExpect(header().exists("Retry-After"))
                .andExpect(header().string("RateLimit-Remaining", "0"))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.retryAfterMs").isNumber());
    }

    @Test
    void weightedCostsAndIndependentKeys() throws Exception {
        String a = key();
        decide("slow", a, 3).andExpect(status().isOk()).andExpect(jsonPath("$.remaining").value(0));
        decide("slow", a, 1).andExpect(status().isTooManyRequests());
        decide("slow", key(), 1).andExpect(status().isOk());
    }

    @Test
    void theSlidingWindowRuleLimitsToFivePerMinute() throws Exception {
        String k = key();
        for (int i = 0; i < 5; i++) decide("login", k, null).andExpect(status().isOk());
        decide("login", k, null).andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"))
                .andExpect(header().string("RateLimit-Policy", "\"login\";q=5;w=60"));
    }

    @Test
    void badRequestsAreRejectedWithStableCodes() throws Exception {
        decide("nope", key(), null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("UNKNOWN_RULE"));
        decide("api", "has{brace}", null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_KEY"));
        decide("api", "x".repeat(257), null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_KEY"));
        decide("api", "", null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_KEY"));
        decide("api", key(), 0).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_COST"));
        decide("api", key(), 201).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_COST"));
        mvc.perform(post("/api/v1/decisions").contentType(MediaType.APPLICATION_JSON).content("{\"rule\":\"api\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(post("/api/v1/decisions").contentType(MediaType.APPLICATION_JSON).content("{\"rule\":\"api\",\"key\":\"k\",\"extra\":1}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(post("/api/v1/decisions").contentType(MediaType.APPLICATION_JSON).content("nonsense"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void keysWithColonsAndAtSignsAreFine() throws Exception {
        decide("api", "user:alice@example.com|2001:db8::1", null).andExpect(status().isOk());
    }

    @Test
    void healthAndMetricsAreExposed() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        decide("api", key(), null);
        String metrics = mvc.perform(get("/actuator/prometheus")).andReturn().getResponse().getContentAsString();
        assertThat(metrics).contains("ratelimit_decisions_total{").contains("outcome=\"allowed\"");
    }
}
