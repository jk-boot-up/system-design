package com.jkbootup.hotel.payments;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.hotel.payments.Payments.Outcome;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Whatever goes wrong on the way, the answer is "unknown" and never "declined". */
class HttpPaymentsTest {
    private HttpServer server;
    private HttpPayments payments;
    private volatile int status = 200;
    private volatile String body = "{}";
    private volatile long delay;

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", x -> {
            try { Thread.sleep(delay); } catch (InterruptedException e) { return; }
            x.sendResponseHeaders(status, body.length());
            x.getResponseBody().write(body.getBytes());
            x.close();
        });
        server.start();
        payments = new HttpPayments("http://localhost:" + server.getAddress().getPort(), Duration.ofMillis(500), JsonMapper.builder().build());
    }

    @AfterEach void stop() { server.stop(0); }

    private Outcome charge() { return payments.charge("k:1", 100, "EUR", "pay_ok").outcome(); }

    @Test void clear_answers_are_passed_on() {
        body = "{\"status\":\"APPROVED\",\"reference\":\"ch_1\"}";
        assertThat(payments.charge("k:1", 100, "EUR", "pay_ok")).isEqualTo(new Payments.Result(Outcome.APPROVED, "ch_1"));
        body = "{\"status\":\"DECLINED\"}";
        assertThat(charge()).isEqualTo(Outcome.DECLINED);
        body = "{\"status\":\"VOIDED\"}";
        assertThat(payments.settle("k:1").outcome()).isEqualTo(Outcome.VOIDED);
    }

    @Test void a_server_error_and_a_broken_answer_are_unknown() {
        status = 500;
        assertThat(charge()).isEqualTo(Outcome.UNKNOWN);
        status = 200;
        body = "<html>gateway</html>";
        assertThat(charge()).isEqualTo(Outcome.UNKNOWN);
        body = "{\"status\":\"SOMETHING_NEW\"}";
        assertThat(charge()).isEqualTo(Outcome.UNKNOWN);
    }

    @Test void a_late_answer_is_unknown() {
        body = "{\"status\":\"APPROVED\"}";
        delay = 2_000;
        assertThat(charge()).isEqualTo(Outcome.UNKNOWN);
    }

    @Test void a_provider_that_is_down_is_unknown_and_refunds_wait() {
        server.stop(0);
        assertThat(charge()).isEqualTo(Outcome.UNKNOWN);
        assertThat(payments.refund("k:1", 100)).isFalse();
    }
}
