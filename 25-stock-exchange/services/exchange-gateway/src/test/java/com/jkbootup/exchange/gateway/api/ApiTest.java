package com.jkbootup.exchange.gateway.api;

import com.jkbootup.exchange.gateway.GatewayProperties;
import com.jkbootup.exchange.gateway.core.Candle;
import com.jkbootup.exchange.gateway.core.Tokens;
import com.jkbootup.exchange.gateway.store.Projection;
import com.jkbootup.exchange.gateway.store.Projector;
import com.jkbootup.exchange.gateway.wire.Answers;
import com.jkbootup.exchange.gateway.wire.EngineGateway;
import com.jkbootup.exchange.gateway.wire.Events;
import com.jkbootup.exchange.gateway.wire.Wire;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(properties = {"exchange.engine-secret=eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee", "exchange.token-secret=tttttttttttttttttttttttttttttttttt", "exchange.dev-tokens=true"})
@Import({Auth.class, AdminController.Time.class})
@EnableConfigurationProperties(GatewayProperties.class)
class ApiTest {
    private static final String GOOD = """
            {"clientOrderId":1,"symbol":"QFTHR","side":"BUY","type":"LIMIT","price":"100.00","quantity":10}""";

    @Autowired MockMvc web;
    @Autowired Auth auth;
    @MockitoBean EngineGateway engine;
    @MockitoBean Projection projection;
    @MockitoBean Projector projector;

    private MockHttpServletRequestBuilder as(int account, boolean operator, MockHttpServletRequestBuilder r) {
        return r.header("Authorization", "Bearer " + auth.issue(new Tokens.Caller(account, operator), 60)).contentType(MediaType.APPLICATION_JSON);
    }

    private void engineSays(Wire.Event... events) {
        when(engine.ask(any())).thenReturn(new Answers.Outcome(List.of(events)));
    }

    @Test
    void anOrderThatTradesAtOnceSaysAtWhichPrices() throws Exception {
        engineSays(Events.accepted(1, 9, 7, 1, true, 10_000, 10, false), Events.trade(2, 9, 9, 7, 6, 3, 8, 0, true, 9_990, 4), Events.trade(3, 9, 9, 7, 3, 4, 8, 0, true, 9_999, 3),
                Events.level(4, 9, true, 10_000, 3, 1));
        web.perform(as(7, false, post("/api/v1/orders")).content(GOOD)).andExpect(status().isCreated()).andExpect(jsonPath("$.orderId").value(9))
                .andExpect(jsonPath("$.status").value("OPEN")).andExpect(jsonPath("$.filled").value(7)).andExpect(jsonPath("$.open").value(3))
                .andExpect(jsonPath("$.averagePrice").value("99.9386")).andExpect(jsonPath("$.fills[1].price").value("99.99")).andExpect(jsonPath("$.eventSeq").value(4));
        verify(engine).ask(argThat(c -> c.account() == 7 && c.price() == 10_000 && c.buy()));
    }

    @Test
    void anOrderSentTwiceIsAnsweredWithTheOrderThatExists() throws Exception {
        engineSays(Events.of(20, 12, Wire.REJECTED, 9, 7, 1, 0, 0, 12, 3));
        when(projector.reached(eq(20L), anyLong())).thenReturn(true);
        when(projection.order(7, 9)).thenReturn(new Projection.OrderRow(9, 7, 1, 0, true, 10_000, 10, 0, 10, 100_000, "FILLED", null, new Timestamp(0), new Timestamp(0)));
        web.perform(as(7, false, post("/api/v1/orders")).content(GOOD)).andExpect(status().isOk()).andExpect(jsonPath("$.repeated").value(true)).andExpect(jsonPath("$.status").value("FILLED"));
    }

    @Test
    void aRefusalHasACodeAProgramCanRead() throws Exception {
        engineSays(Events.of(20, 12, Wire.REJECTED, 0, 7, 1, 0, 0, 3, 1));
        web.perform(as(7, false, post("/api/v1/orders")).content(GOOD)).andExpect(status().is(422)).andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS")).andExpect(jsonPath("$.status").value(422));
    }

    @Test
    void anUnknownOutcomeTellsTheCallerToAskAgain() throws Exception {
        when(engine.ask(any())).thenThrow(new EngineGateway.UnknownOutcomeException());
        web.perform(as(7, false, post("/api/v1/orders")).content(GOOD)).andExpect(status().is(503)).andExpect(jsonPath("$.code").value("OUTCOME_UNKNOWN"))
                .andExpect(r -> org.assertj.core.api.Assertions.assertThat(r.getResponse().getHeader("Retry-After")).isEqualTo("1"));
    }

    @Test
    void badOrdersNeverReachTheEngine() throws Exception {
        for (String[] change : new String[][]{{"\"100.00\"", "\"100.001\""}, {"\"100.00\"", "\"9999.00\""}, {":10}", ":0}"}, {"BUY", "HOLD"}, {"LIMIT", "HOPE"}, {"Id\":1", "Id\":-1"}, {"LIMIT", "MARKET"}}) {
            web.perform(as(7, false, post("/api/v1/orders")).content(GOOD.replace(change[0], change[1]))).andExpect(status().isBadRequest());
        }
        web.perform(as(7, false, post("/api/v1/orders")).content(GOOD.replace("QFTHR", "NOPE"))).andExpect(status().isNotFound());
        verify(engine, never()).ask(any());
    }

    @Test
    void withoutATokenThereAreNoOrdersAndNoAccounts() throws Exception {
        web.perform(post("/api/v1/orders").contentType(MediaType.APPLICATION_JSON).content(GOOD)).andExpect(status().isUnauthorized());
        web.perform(get("/api/v1/account").header("Authorization", "Bearer 7.op.9999999999.forged")).andExpect(status().isUnauthorized());
    }

    @Test
    void onlyAnOperatorMakesMoneyAndStopsTheMarket() throws Exception {
        String deposit = "{\"reference\":1,\"amount\":\"5.00\"}";
        web.perform(as(7, false, post("/api/v1/admin/accounts/7/deposits")).content(deposit)).andExpect(status().isForbidden());
        web.perform(as(7, false, post("/api/v1/admin/market/QFTHR/halt"))).andExpect(status().isForbidden());
        engineSays(Events.deposited(5, 7, -1, 500));
        web.perform(as(1, true, post("/api/v1/admin/accounts/7/deposits")).content(deposit)).andExpect(status().isOk()).andExpect(jsonPath("$.eventSeq").value(5));
        verify(engine).ask(argThat(c -> c.clientOrderId() == -1 && c.amount() == 500));
    }

    @Test
    void cancellingAgainIsAnsweredFromTheHistory() throws Exception {
        engineSays(Events.of(30, 15, Wire.REJECTED, 9, 7, 0, 0, 0, 9, 1));
        when(projector.reached(anyLong(), anyLong())).thenReturn(true);
        when(projection.order(7, 9)).thenReturn(new Projection.OrderRow(9, 7, 1, 0, true, 10_000, 10, 0, 0, 0, "CANCELED", "BY_OWNER", new Timestamp(0), new Timestamp(0)));
        web.perform(as(7, false, delete("/api/v1/orders/9"))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELED"));
        web.perform(as(8, false, delete("/api/v1/orders/9"))).andExpect(status().isNotFound());
    }

    @Test
    void whatIsReservedIsNotAvailable() throws Exception {
        when(projection.balances(7)).thenReturn(Map.of(-1, 100_000L, 0, 12L));
        when(projection.reservedCash(7)).thenReturn(30_000L);
        web.perform(as(7, false, get("/api/v1/account"))).andExpect(jsonPath("$.available").value("700.00")).andExpect(jsonPath("$.shares.QFTHR").value(12));
    }

    @Test
    void candlesAreWidenedOnRequest() throws Exception {
        when(projection.minutes(eq(0), anyInt())).thenReturn(List.of(new Candle(0, 1, 5, 1, 4, 10, 2), new Candle(60, 4, 9, 3, 8, 5, 1), new Candle(300, 8, 8, 8, 8, 1, 1)));
        web.perform(get("/api/v1/market/QFTHR/candles?interval=5m")).andExpect(jsonPath("$.length()").value(2)).andExpect(jsonPath("$[0].high").value("0.09")).andExpect(jsonPath("$[0].volume").value(15));
        web.perform(get("/api/v1/market/QFTHR/candles?interval=7m")).andExpect(status().isBadRequest());
    }
}
