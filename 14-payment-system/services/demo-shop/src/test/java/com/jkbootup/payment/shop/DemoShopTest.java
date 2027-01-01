package com.jkbootup.payment.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DemoShopTest {
    private record Seen(String path, String auth, String key, String body) {}
    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private final HttpClient http = HttpClient.newHttpClient();
    private HttpServer payments;
    private DemoShop shop;
    private int port;

    @BeforeEach void start() throws Exception {
        payments = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        payments.createContext("/", x -> {
            String path = x.getRequestURI().getPath();
            seen.add(new Seen(path, x.getRequestHeaders().getFirst("Authorization"), x.getRequestHeaders().getFirst("Idempotency-Key"), new String(x.getRequestBody().readAllBytes())));
            byte[] b = (path.endsWith("/merchants") ? "{\"apiKey\":\"sk_shop\"}" : "{\"id\":\"p\"}").getBytes();
            x.sendResponseHeaders(201, b.length);
            x.getResponseBody().write(b);
            x.close();
        });
        payments.start();
        shop = new DemoShop(0, "http://127.0.0.1:" + payments.getAddress().getPort(), "operator", "http://provider");
        port = shop.start();
    }
    @AfterEach void stop() { shop.stop(); payments.stop(0); http.close(); }

    private HttpResponse<String> post(String path, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test void thePriceComesFromTheShopAndTheKeyFromTheOrder() throws Exception {
        String order = "{\"item\":\"tea\",\"token\":\"tok_abcdefgh\",\"order\":\"order-0001\",\"amount\":1}";
        assertEquals(201, post("/api/pay", order).statusCode());
        post("/api/pay", order);
        var pays = seen.stream().filter(s -> s.path().equals("/v1/payments")).toList();
        assertTrue(pays.getFirst().body().contains("\"amount\":1250"));
        assertEquals("Bearer sk_shop", pays.getFirst().auth());
        assertEquals(pays.get(0).key(), pays.get(1).key());
        assertEquals(1, seen.stream().filter(s -> s.path().endsWith("/merchants")).count());
    }

    @Test void nothingStrangeIsPassedOn() throws Exception {
        assertEquals(400, post("/api/pay", "{\"item\":\"gold\",\"token\":\"tok_abcdefgh\",\"order\":\"order-0001\"}").statusCode());
        assertEquals(400, post("/api/pay", "not json").statusCode());
        assertEquals(404, post("/api/payments/..%2Foperator", "{}").statusCode());
        assertTrue(seen.isEmpty());
    }

    @Test void thePageAllowsOnlyTheProvidersFrameAndHoldsNoSecret() throws Exception {
        var r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/")).build(), HttpResponse.BodyHandlers.ofString());
        assertTrue(r.headers().firstValue("Content-Security-Policy").orElse("").contains("frame-src http://provider"));
        assertFalse(r.body().contains("operator") || r.body().contains("sk_"));
    }
}
