package com.jkbootup.auction.settlement;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.auction.settlement.SettlementApplication.Settings;
import com.jkbootup.auction.settlement.SettlementStore.Order;
import com.jkbootup.auction.settlement.SettlementStore.Status;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** On a real PostgreSQL. Run with: ./gradlew test -PwithContainers */
@Tag("containers")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "settlement.handover-secret=fedcba9876543210fedcba9876543210", "settlement.jobs-enabled=false", "settlement.retry-wait=1ms", "settlement.lease=200ms"})
@Timeout(90)
class SettlementIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");

    static { POSTGRES.start(); }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired SettlementStore store;
    @Autowired SettlementWorker worker;
    @Autowired PaymentProvider provider;
    @Autowired HandoverSignature signature;
    @Autowired Settings settings;
    @Autowired JdbcClient jdbc;
    @LocalServerPort int port;

    @BeforeEach void clean() { jdbc.sql("TRUNCATE settlement, simulated_provider_charge").update(); }

    static Order order(long auction, String buyer) { return new Order(auction, buyer, "seller", 125_00, "Camera", Instant.parse("2026-12-07T10:00:00Z")); }

    int charges() { return jdbc.sql("SELECT count(*) FROM simulated_provider_charge").query(Integer.class).single(); }

    HttpResponse<String> handOver(String body, String signed) throws Exception {
        String at = Long.toString(Instant.now().getEpochSecond());
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/internal/v1/settlements"))
            .header("Content-Type", "application/json").header("X-Handover-Time", at).header("X-Handover-Signature", signature.sign(at, signed))
            .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test void theSameOrderTwiceIsOneSettlementAndOneCharge() throws Exception {
        String body = "{\"auctionId\":7,\"buyer\":\"asha\",\"seller\":\"seller\",\"amount\":12500,\"title\":\"Camera\",\"soldAt\":\"2026-12-07T10:00:00Z\"}";
        assertThat(handOver(body, body).statusCode()).isEqualTo(201);
        worker.runOnce();
        assertThat(handOver(body, body).statusCode()).isEqualTo(200);
        worker.runOnce();
        assertThat(charges()).isEqualTo(1);
        assertThat(store.find(7).orElseThrow().status()).isEqualTo(Status.PAID);
        assertThat(handOver(body.replace("12500", "1"), body.replace("12500", "1")).statusCode()).as("another amount for the same sale").isEqualTo(409);
        assertThat(handOver(body.replace("12500", "1"), body).statusCode()).as("changed after signing").isEqualTo(401);
        assertThat(handOver("{\"auctionId\":8}", "{\"auctionId\":8}").statusCode()).isEqualTo(400);
    }

    @Test void theProcessDiesBetweenTheChargeAndTheRecordAndTheBuyerPaysOnce() throws Exception {
        store.accept(order(1, "asha"));
        PaymentProvider dyingAfterCharge = (key, payer, amount) -> {
            provider.charge(key, payer, amount);
            throw new IllegalStateException("the process dies here");
        };
        new SettlementWorker(store, dyingAfterCharge, settings, new SimpleMeterRegistry()).runOnce();
        assertThat(store.find(1).orElseThrow().status()).isEqualTo(Status.DUE);
        assertThat(charges()).isEqualTo(1);
        assertThat(worker.runOnce()).as("the lease still runs").isZero();
        Thread.sleep(300);
        worker.runOnce();
        assertThat(store.find(1).orElseThrow().status()).isEqualTo(Status.PAID);
        assertThat(charges()).isEqualTo(1);
    }

    @Test void threeRefusalsMakeItUnpaidAndNoFourthIsTried() throws Exception {
        store.accept(order(2, "declined-dora"));
        for (int i = 0; i < 5; i++) { worker.runOnce(); Thread.sleep(20); }
        var s = store.find(2).orElseThrow();
        assertThat(s.status()).isEqualTo(Status.UNPAID);
        assertThat(s.attempts()).isEqualTo(3);
        assertThat(s.lastError()).isEqualTo("card refused");
        assertThat(charges()).isZero();
    }

    @Test void manyWorkersShareTheWorkWithoutChargingTwice() throws Exception {
        for (int i = 1; i <= 100; i++) store.accept(order(i, "buyer-" + i));
        var work = new ArrayList<Callable<Integer>>();
        for (int i = 0; i < 12; i++) work.add(worker::runOnce);
        int taken = 0;
        try (var pool = Executors.newFixedThreadPool(4)) { for (var f : pool.invokeAll(work)) taken += f.get(); }
        assertThat(taken).isGreaterThanOrEqualTo(100);
        assertThat(charges()).isEqualTo(100);
        assertThat(jdbc.sql("SELECT count(*) FROM settlement WHERE status = 'PAID' AND attempts = 1").query(Integer.class).single()).isEqualTo(100);
    }
}
