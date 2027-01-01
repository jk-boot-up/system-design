package com.jkbootup.exchange.ha;

import com.jkbootup.exchange.core.Command;
import com.jkbootup.exchange.core.Event;
import com.jkbootup.exchange.core.Reason;
import com.jkbootup.exchange.net.ExchangeClient;
import com.jkbootup.exchange.net.Hello;
import com.jkbootup.exchange.ops.AdminServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;

import static com.jkbootup.exchange.core.Rules.*;
import static com.jkbootup.exchange.ha.Cluster.ask;
import static com.jkbootup.exchange.ha.Cluster.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What members, the gateway and strangers see on the wire. */
@Timeout(60)
class OrderPortTest {
    @TempDir Path dir;
    private Cluster x;

    @BeforeEach
    void open() throws IOException {
        x = new Cluster(dir);
        x.a.start();
        await("a leads", () -> x.a.leads());
        try (ExchangeClient g = x.a.login(Hello.GATEWAY, 0, 0)) {
            Cluster.fund(g, 1, 2, 3);
            await("money arrived and was reported", () -> x.a.node.pipeline().endToEnd.count() == 6);
        }
    }

    @AfterEach
    void close() throws IOException {
        x.close();
    }

    @Test
    void bothSidesOfATradeHearOfItAndNeitherLearnsWhoTheOtherWas() throws IOException {
        try (ExchangeClient ada = x.a.login(Hello.ORDERS, 1, 0); ExchangeClient ben = x.a.login(Hello.ORDERS, 2, 0)) {
            long ask = ask(ada, Command.order(1, 1, 0, SELL, LIMIT, 10_000, 5)).orderId;
            ben.send(Command.order(2, 1, 0, BUY, LIMIT, 10_000, 3));
            Event e = new Event();
            ben.read(e);
            ben.read(e);
            assertThat(e.toString()).isEqualTo("trade 3@10000 #" + e.orderId + " with #0");
            assertThat(e.otherAccount).isZero();
            ada.read(e);
            assertThat(e.type).isEqualTo(Event.TRADE);
            assertThat(e.orderId).isEqualTo(ask);
            assertThat(e.side).isEqualTo(SELL);
            assertThat(e.remaining).isEqualTo(2);
            assertThat(e.otherAccount).isZero();
            assertThat(e.otherOrderId).isZero();
        }
    }

    @Test
    void aFeedStartsAtAnyEventAndMissesNone() throws IOException {
        try (ExchangeClient ada = x.a.login(Hello.ORDERS, 1, 0)) {
            for (int i = 1; i <= 200; i++) ada.add(Command.order(1, i, 0, BUY, LIMIT, 9_500, 1));
            ada.flush();
            try (ExchangeClient feed = x.a.login(Hello.FEED, 0, 7)) {
                Event e = new Event();
                for (long n = 7; n <= 6 + 400; n++) {
                    feed.read(e);
                    assertThat(e.eventSeq).isEqualTo(n);
                }
            }
        }
    }

    @Test
    void aWrongSecretAStrangerAndAStandbyAreRefused() throws IOException {
        assertThatThrownBy(() -> new ExchangeClient("localhost", x.a.node.orderPort(), "another-secret", new Hello(Hello.ORDERS, 1, 0, 0), 1, 2_000)).hasMessageContaining("BAD_LOGIN");
        assertThatThrownBy(() -> x.a.login(Hello.ORDERS, 10_001, 0)).hasMessageContaining("BAD_LOGIN");
        x.b.start();
        await("b follows", () -> x.a.node.standbyInSync());
        assertThatThrownBy(() -> x.b.login(Hello.ORDERS, 1, 0)).hasMessageContaining("NOT_PRIMARY");
    }

    @Test
    void anOldGreetingCannotBeUsedAgain() {
        byte[] hello = new Hello(Hello.GATEWAY, 0, 0, 0).encode(Cluster.SECRET, 1_000_000);
        assertThat(Hello.decode(hello, Cluster.SECRET, 1_020_000)).isNotNull();
        assertThat(Hello.decode(hello, Cluster.SECRET, 1_040_000)).isNull();
        hello[4] = Hello.ORDERS;
        assertThat(Hello.decode(hello, Cluster.SECRET, 1_000_000)).isNull();
    }

    @Test
    void aMemberWhoOrdersForSomebodyElseOrMakesMoneyIsDisconnected() throws IOException {
        for (Command c : new Command[]{Command.order(2, 1, 0, BUY, LIMIT, 9_000, 1), Command.deposit(1, 9, CASH, 1_000_000)}) {
            try (ExchangeClient ada = x.a.login(Hello.ORDERS, 1, 0)) {
                ada.send(c);
                assertThatThrownBy(() -> ada.read(new Event())).isInstanceOf(IOException.class);
            }
        }
        assertThat(x.a.node.lastSeq()).as("nothing reached the sequencer").isEqualTo(6);
    }

    @Test
    void aFloodOfOneMemberDoesNotPushAnotherToTheEndOfTheQueue() throws Exception {
        try (ExchangeClient flood = x.a.login(Hello.ORDERS, 1, 0); ExchangeClient calm = x.a.login(Hello.ORDERS, 2, 0)) {
            int n = 60_000;
            Thread sender = Thread.ofPlatform().start(() -> {
                try {
                    for (int i = 1; i <= n; i++) {
                        flood.add(Command.order(1, i, 0, BUY, LIMIT, 9_000, 1));
                        if (i % 1_000 == 0) flood.flush();
                    }
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });
            java.util.concurrent.CompletableFuture<Void> reader = java.util.concurrent.CompletableFuture.runAsync(() -> {
                try {                                                   // a member who does not read would be cut off
                    Event f = new Event();
                    for (int i = 0; i < n; i++) flood.read(f);
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
            await("the flood has begun", () -> x.a.node.lastSeq() > 500);
            long before = x.a.node.lastSeq();
            Event e = ask(calm, Command.order(2, 1, 0, BUY, LIMIT, 9_100, 1));
            reader.get(60, java.util.concurrent.TimeUnit.SECONDS);
            sender.join();
            assertThat(e.type).isEqualTo(Event.ACCEPTED);
            assertThat(e.commandSeq - before).as("commands that came before the calm member's").isLessThan(n / 2);
        }
    }

    @Test
    void aMemberWhoNeverReadsIsCutOffAndTheExchangeGoesOn() throws Exception {
        ExchangeClient deaf = x.a.login(Hello.ORDERS, 1, 0);
        try (deaf; ExchangeClient calm = x.a.login(Hello.ORDERS, 2, 0)) {
            Thread sender = Thread.ofPlatform().start(() -> {
                try {
                    for (int i = 1; i <= 120_000; i++) {
                        deaf.add(Command.order(1, i, 0, BUY, LIMIT, 9_000, 1));
                        if (i % 1_000 == 0) deaf.flush();
                    }
                } catch (IOException e) {
                    // expected: the exchange closed the connection
                }
            });
            sender.join();
            assertThat(ask(calm, Command.order(2, 1, 0, BUY, LIMIT, 9_100, 1)).type).isEqualTo(Event.ACCEPTED);
        }
    }

    @Test
    void theAnswerThatGotLostIsGivenAgain() throws IOException {
        long id;
        try (ExchangeClient ada = x.a.login(Hello.ORDERS, 1, 0)) {
            id = ask(ada, Command.order(1, 55, 0, BUY, LIMIT, 9_500, 5)).orderId;
        }
        try (ExchangeClient ada = x.a.login(Hello.ORDERS, 1, 0)) {
            Event e = ask(ada, Command.order(1, 55, 0, BUY, LIMIT, 9_500, 5));
            assertThat(e.reason).isEqualTo(Reason.DUPLICATE);
            assertThat(e.orderId).isEqualTo(id);
        }
    }

    @Test
    void healthStateMetricsAndSnapshotOverHttp() throws Exception {
        try (AdminServer admin = new AdminServer(0, x.a.node, Cluster.SECRET); HttpClient http = HttpClient.newHttpClient()) {
            String base = "http://localhost:" + admin.port();
            assertThat(get(http, base + "/health/ready").statusCode()).isEqualTo(200);
            assertThat(get(http, base + "/state").body()).contains("\"role\":\"PRIMARY\"", "\"last\":6");
            assertThat(get(http, base + "/metrics").body()).contains("exchange_commands_total 6", "exchange_order_seconds{quantile=\"0.99\"}");
            assertThat(get(http, base + "/snapshot").statusCode()).isEqualTo(405);
            HttpRequest.Builder post = HttpRequest.newBuilder(URI.create(base + "/snapshot")).POST(HttpRequest.BodyPublishers.noBody());
            assertThat(http.send(post.build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
            assertThat(http.send(post.header("Authorization", "Bearer " + Cluster.SECRET).build(), HttpResponse.BodyHandlers.ofString()).body()).contains("snapshot-0000000000000006.bin");
        }
    }

    private static HttpResponse<String> get(HttpClient http, String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString());
    }
}
