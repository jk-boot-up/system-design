package com.jkbootup.ids.api;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jkbootup.ids.Config.Codes;
import com.jkbootup.ids.IdProperties;
import com.jkbootup.ids.LabClock;
import com.jkbootup.ids.core.IdLayout;
import com.jkbootup.ids.core.IdRange;
import com.jkbootup.ids.core.SegmentAllocator.UnknownTagException;
import com.jkbootup.ids.core.SnowflakeGenerator;
import com.jkbootup.ids.core.UuidV7Generator;
import com.jkbootup.ids.lease.LeaseKeeper;
import com.jkbootup.ids.lease.MemoryLeaseStore;
import com.jkbootup.ids.series.NumberSeries;
import com.jkbootup.ids.series.PostgresSeriesStore;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ApiTest {
    final LabClock clock = new LabClock();
    final MemoryLeaseStore leases = new MemoryLeaseStore(System::currentTimeMillis, 1);
    final SnowflakeGenerator generator = new SnowflakeGenerator(clock, 50, 0);
    final LeaseKeeper keeper = new LeaseKeeper(leases, generator, clock, "test", 60_000);
    final PostgresSeriesStore seriesStore = mock(PostgresSeriesStore.class);

    MockMvc api(boolean lab, String operatorKey) {
        IdProperties p = new IdProperties(Duration.ofSeconds(60), Duration.ofSeconds(10), Duration.ofMillis(50), Duration.ZERO, 5000, 1000, 1_000_000,
                Duration.ofSeconds(15), operatorKey, "", lab);
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        NumberSeries series = new NumberSeries((tag, size) -> {
            if (!tag.equals("orders")) throw new UnknownTagException(tag);
            return new IdRange(1, 1 + size);
        }, clock, p, meters);
        return MockMvcBuilders.standaloneSetup(new IdController(generator, new UuidV7Generator(clock, new Random(17)), series, seriesStore, keeper,
                new Codes(Optional.empty()), p, clock, meters)).setControllerAdvice(new Problems(meters)).build();
    }

    MockMvc api;

    @BeforeEach
    void start() {
        keeper.tick();
        api = api(true, "secret");
    }

    @Test
    void identifiersAreTextBecauseJavaScriptWouldRoundThem() throws Exception {
        api.perform(post("/v1/ids/snowflake?count=3")).andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("snowflake"))
                .andExpect(jsonPath("$.ids.length()").value(3)).andExpect(jsonPath("$.ids[0]").isString());
    }

    @Test
    void aCountOutsideTheLimitsIsABadRequest() throws Exception {
        for (String count : new String[] {"0", "-1", "5001", "many"})
            api.perform(post("/v1/ids/snowflake?count=" + count)).andExpect(status().isBadRequest());
    }

    @Test
    void aWrongClockIsAProblemWithATimeToRetry() throws Exception {
        api.perform(post("/v1/ids/snowflake")).andExpect(status().isOk());
        api.perform(post("/v1/lab/clock?offsetMs=-3000")).andExpect(status().isOk());
        api.perform(post("/v1/ids/snowflake")).andExpect(status().isServiceUnavailable()).andExpect(header().string("Retry-After", "3"))
                .andExpect(jsonPath("$.type").value("urn:problem:ids:clock-behind")).andExpect(jsonPath("$.retryAfterMs").isNumber());
        api.perform(post("/v1/ids/uuid7")).andExpect(status().isOk());
    }

    @Test
    void outsideTheLaboratoryNobodyMovesTheClock() throws Exception {
        api(false, "secret").perform(post("/v1/lab/clock?offsetMs=-3000")).andExpect(status().isNotFound());
    }

    @Test
    void operatorEndpointsNeedTheKeyAndAreClosedWithoutOne() throws Exception {
        String body = "{\"startAt\":1}";
        api.perform(put("/v1/series/orders").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        api.perform(put("/v1/series/orders").contentType(MediaType.APPLICATION_JSON).content(body).header("X-Operator-Key", "guess")).andExpect(status().isForbidden());
        api(true, "").perform(put("/v1/series/orders").contentType(MediaType.APPLICATION_JSON).content(body).header("X-Operator-Key", "")).andExpect(status().isForbidden());
        when(seriesStore.create("orders", 1)).thenReturn(true);
        api.perform(put("/v1/series/orders").contentType(MediaType.APPLICATION_JSON).content(body).header("X-Operator-Key", "secret")).andExpect(status().isCreated());
    }

    @Test
    void anUnknownSeriesIsNotFoundAndABadNameIsABadRequest() throws Exception {
        api.perform(post("/v1/series/orders/numbers?count=2")).andExpect(status().isOk()).andExpect(jsonPath("$.ids[1]").value("2"));
        api.perform(post("/v1/series/ordres/numbers")).andExpect(status().isNotFound());
        api.perform(post("/v1/series/Orders!/numbers")).andExpect(status().isBadRequest());
    }

    @Test
    void anIdentifierExplainsItself() throws Exception {
        long id = IdLayout.compose(IdLayout.tick(1000, 5), 9);
        api.perform(get("/v1/ids/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.worker").value(9)).andExpect(jsonPath("$.sequence").value(5));
        api.perform(get("/v1/ids/019b76da-a800-7000-8000-000000000000")).andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("uuid7"));
        api.perform(get("/v1/ids/abc")).andExpect(status().isBadRequest());
        api.perform(get("/v1/ids/-5")).andExpect(status().isBadRequest());
    }
}
