package com.jkbootup.ratelimiter.api;

import static org.assertj.core.api.Assertions.assertThat;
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

/**
 * Chaos test: the Redis container is frozen (connections stay open, commands never answer), so every call hits the 50 ms
 * timeout, the breaker opens, and the failure policies take over. Then Redis is thawed and the service recovers by itself.
 */
@Tag("containers")
@SpringBootTest(properties = {"ratelimit.fallback-instances=2", "ratelimit.breaker.open-duration=1s",
        "ratelimit.breaker.minimum-calls=5", "ratelimit.breaker.sliding-window-size=10", "spring.data.redis.timeout=50ms"})
@AutoConfigureMockMvc
class OutageIT {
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

    private ResultActions decide(String rule, String key) throws Exception {
        return mvc.perform(post("/api/v1/decisions").contentType(MediaType.APPLICATION_JSON)
                .content("{\"rule\":\"" + rule + "\",\"key\":\"" + key + "\"}"));
    }

    @Test
    void failOpenRulesDegradeFailClosedRulesRefuseAndBothRecover() throws Exception {
        String k = UUID.randomUUID().toString();
        decide("api", k).andExpect(status().isOk()).andExpect(jsonPath("$.degraded").value(false));   // healthy first

        REDIS.getDockerClient().pauseContainerCmd(REDIS.getContainerId()).exec();
        try {
            int degraded = 0;
            for (int i = 0; i < 40; i++) {                       // the first calls time out; then the breaker opens
                var r = decide("api", k).andReturn().getResponse();
                assertThat(r.getStatus()).isIn(200, 429);        // never a 5xx for a fail-open rule
                if (r.getContentAsString().contains("\"degraded\":true")) degraded++;
            }
            assertThat(degraded).isEqualTo(40);

            decide("login", k).andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Retry-After", "5"))
                    .andExpect(jsonPath("$.code").value("STORE_UNAVAILABLE"));
        } finally {
            REDIS.getDockerClient().unpauseContainerCmd(REDIS.getContainerId()).exec();
        }

        Thread.sleep(1_300);                                      // open duration passes; half-open probes succeed
        boolean recovered = false;
        for (int i = 0; i < 20 && !recovered; i++) {
            recovered = decide("api", UUID.randomUUID().toString()).andReturn().getResponse().getContentAsString().contains("\"degraded\":false");
            if (!recovered) Thread.sleep(200);
        }
        assertThat(recovered).as("the service returns to the shared store by itself").isTrue();
        decide("login", UUID.randomUUID().toString()).andExpect(status().isOk());
    }
}
