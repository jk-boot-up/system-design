package com.jkbootup.payment.provider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jkbootup.payment.provider.Provider.Operation;
import com.jkbootup.payment.provider.Provider.Request;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ProviderTest {
    private final AtomicInteger announced = new AtomicInteger();
    private final Provider provider = new Provider(Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC), _ -> announced.incrementAndGet());
    private static final LocalDate DAY = LocalDate.of(2026, 12, 7);

    private Operation authorize(String key, TestCard card, long amount) { return provider.operate(key, new Request("AUTHORIZE", amount, "EUR", provider.tokenize(card.number()).token(), null)); }

    @Test void everyTestCardHasAGoodCheckDigit() {
        for (TestCard c : TestCard.values()) assertTrue(TestCard.checkDigit(c.number()), c.name());
        assertFalse(TestCard.checkDigit("4242424242424241"));
        assertThrows(Provider.BadRequest.class, () -> provider.tokenize("1234"));
    }

    @Test void oneKeyMovesMoneyOnceEvenForSixtyFourCallersAtOnce() {
        Operation a = authorize("auth-key", TestCard.APPROVED, 500);
        var capture = new Request("CAPTURE", 500, "EUR", null, a.providerRef());
        var results = IntStream.range(0, 64).parallel().mapToObj(_ -> provider.operate("capture-key", capture)).distinct().toList();
        assertEquals(1, results.size());
        assertEquals(1L, provider.totals().get("captures"));
        assertEquals(2, announced.get());
        assertThrows(Provider.BadRequest.class, () -> provider.operate("capture-key", new Request("CAPTURE", 400, "EUR", null, a.providerRef())));
        assertSame(results.getFirst(), provider.find("capture-key"));
    }

    @Test void refusals() {
        assertEquals("card_declined", authorize("k1", TestCard.DECLINED, 500).code());
        Operation a = authorize("k2", TestCard.APPROVED, 500);
        assertEquals("not_capturable", provider.operate("k3", new Request("CAPTURE", 501, "EUR", null, a.providerRef())).code());
        provider.operate("k4", new Request("CAPTURE", 300, "EUR", null, a.providerRef()));
        assertEquals("not_voidable", provider.operate("k5", new Request("VOID", 500, "EUR", null, a.providerRef())).code());
        assertEquals("more_than_captured", provider.operate("k6", new Request("REFUND", 301, "EUR", null, a.providerRef())).code());
    }

    @Test void theReportHasWhatMovedAndSaysHowManyLines() {
        Operation a = authorize("k1", TestCard.REPORT_DIFFERS, 5_000);
        provider.operate("k2", new Request("CAPTURE", 5_000, "EUR", null, a.providerRef()));
        provider.strayCapture(700, "EUR");
        String[] lines = provider.report(DAY).split("\n");
        assertEquals(4, lines.length);
        assertTrue(lines[1].endsWith(",k2,CAPTURE,4999,70,EUR"), lines[1]);
        assertEquals("end,2", lines[3]);
        assertEquals("end,0", provider.report(DAY.plusDays(1)).split("\n")[1]);
    }

    /** The whole simulator over HTTP, with a receiver that refuses the first delivery. */
    @Test void webhooksAreSignedAndDeliveredAgainUntilTheyAreAccepted() throws Exception {
        BlockingQueue<String[]> received = new LinkedBlockingQueue<>();
        AtomicInteger calls = new AtomicInteger();
        HttpServer receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        receiver.createContext("/", x -> {
            received.add(new String[] {x.getRequestHeaders().getFirst("Provider-Signature"), new String(x.getRequestBody().readAllBytes())});
            x.sendResponseHeaders(calls.incrementAndGet() == 1 ? 500 : 200, -1);
            x.close();
        });
        receiver.start();
        var sim = new ProviderSimulator(0, "provider-key-0123456", "webhook-secret-0123456", List.of("http://127.0.0.1:" + receiver.getAddress().getPort() + "/"), "http://shop", 0, 10, Clock.systemUTC());
        int port = sim.start();
        try (HttpClient http = HttpClient.newHttpClient()) {
            String token = send(http, port, "/v1/tokens", "{\"number\":\"4242 4242 4242 4242\"}", "x").split("\"token\":\"")[1].split("\"")[0];
            String body = "{\"type\":\"AUTHORIZE\",\"amount\":500,\"currency\":\"EUR\",\"cardToken\":\"" + token + "\"}";
            assertTrue(send(http, port, "/v1/operations", body, "wrong").contains("unknown key"));
            assertTrue(send(http, port, "/v1/operations", body, "provider-key-0123456").contains("succeeded"));
            String[] a = received.poll(5, TimeUnit.SECONDS), b = received.poll(5, TimeUnit.SECONDS);
            assertEquals(a[1], b[1], "the same event again, with the same id");
            String time = b[0].substring(2, b[0].indexOf(','));
            assertEquals("t=" + time + ",v1=" + Webhooks.sign("webhook-secret-0123456", time + "." + b[1]), b[0]);
        } finally { sim.stop(); receiver.stop(0); }
    }
    private static String send(HttpClient http, int port, String path, String body, String key) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Authorization", "Bearer " + key).header("Idempotency-Key", "a-key-of-some-length")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()).body();
    }
}
