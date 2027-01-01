package com.jkbootup.payment.service;

import com.jkbootup.payment.core.Account;
import com.jkbootup.payment.core.Fingerprint;
import com.jkbootup.payment.core.Reconciler.Row;
import com.jkbootup.payment.core.WebhookSignature;
import com.jkbootup.payment.provider.ProviderGateway.Answer;
import com.jkbootup.payment.service.PaymentService.NewPayment;
import com.jkbootup.payment.service.PaymentService.Outcome;
import com.jkbootup.payment.store.LedgerStore;
import com.jkbootup.payment.store.PaymentStore;
import com.jkbootup.payment.store.PaymentStore.Merchant;
import com.jkbootup.payment.store.PaymentStore.Operation;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The whole service on a real PostgreSQL, with a provider and a clock that the test controls. The background workers are off: a test calls them when it wants them. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "payment.operator-key=" + ContainerTest.OPERATOR, "payment.provider.api-key=unused-provider-key", "payment.webhook.secrets=" + ContainerTest.WEBHOOK_SECRET,
        "payment.recovery.enabled=false", "payment.outbox.enabled=false", "payment.ledger.checkpoint-interval=1h", "payment.recovery.max-attempts=3", "logging.structured.format.console="})
@Import(ContainerTest.Doubles.class)
abstract class ContainerTest {
    static final String OPERATOR = "operator-key-for-tests-0123456789", WEBHOOK_SECRET = "webhook-secret-for-tests";
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine").withCommand("postgres", "-c", "shared_buffers=64MB", "-c", "fsync=off");
    static { POSTGRES.start(); }

    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @TestConfiguration static class Doubles {
        @Bean @Primary MutableClock testClock() { return new MutableClock(); }
        @Bean @Primary ScriptedProvider testProvider() { return new ScriptedProvider(); }
    }

    @Autowired PaymentService payments;
    @Autowired RecoveryWorker recovery;
    @Autowired OutcomeApplier applier;
    @Autowired WebhookService webhooks;
    @Autowired PayoutService payouts;
    @Autowired ReconciliationService reconciliation;
    @Autowired PaymentStore store;
    @Autowired LedgerStore ledger;
    @Autowired JdbcClient db;
    @Autowired TransactionTemplate tx;
    @Autowired MutableClock clock;
    @Autowired ScriptedProvider provider;
    @LocalServerPort int port;

    record Shop(UUID id, String key) {}
    Shop shop() { return shop(290, 30); }
    Shop shop(int bps, long fixed) {
        String key = "sk_" + UUID.randomUUID();
        UUID id = UUID.randomUUID();
        store.createMerchant(new Merchant(id, "test shop", bps, fixed), Fingerprint.sha256(key), clock.instant());
        return new Shop(id, key);
    }

    static String key() { return UUID.randomUUID().toString(); }
    static String token() { return "tok_" + UUID.randomUUID().toString().replace("-", ""); }
    Outcome pay(Shop s, long amount) { return payments.pay(s.id(), key(), new NewPayment("order", amount, "EUR", token(), true)); }
    Outcome authorize(Shop s, long amount) { return payments.pay(s.id(), key(), new NewPayment("order", amount, "EUR", token(), false)); }
    long owed(Shop s) { return -ledger.balance(Account.merchantPayable(s.id(), "EUR").code()); }
    long journals(UUID payment) { return db.sql("SELECT count(*) FROM journal WHERE payment_id = ?").param(payment).query(Long.class).single(); }
    List<String> events(UUID payment) { return db.sql("SELECT type FROM outbox WHERE key = ? ORDER BY id").param(payment.toString()).query(String.class).list(); }
    Operation last(UUID payment) { return store.operations(payment).getLast(); }
    static Answer yes(Operation o) { return new Answer.Succeeded("ref_" + o.id(), o.amount()); }
    static Row row(Operation o, long gross, long fee) { return new Row("ref_" + o.id(), o.id().toString(), o.type(), gross, fee, o.currency()); }

    /** Starts all of them at the same moment and returns what each gave back: a value or the exception. */
    static List<Object> together(int n, java.util.function.IntFunction<Callable<Object>> work) throws Exception {
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Object>> running = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                Callable<Object> c = work.apply(i);
                running.add(threads.submit(() -> { go.await(); try { return c.call(); } catch (Exception e) { return e; } }));
            }
            go.countDown();
            List<Object> out = new ArrayList<>();
            for (var f : running) out.add(f.get());
            return out;
        }
    }

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    HttpResponse<String> call(String method, String path, String bearer, String body, String... headers) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
        if (bearer != null) b.header("Authorization", "Bearer " + bearer);
        if (headers.length > 0) b.headers(headers);
        return HTTP.send(b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    String event(String type, Operation o, long amount) {
        return "{\"id\":\"evt_" + UUID.randomUUID() + "\",\"type\":\"" + type + "\",\"operationKey\":\"" + o.id() + "\",\"providerRef\":\"ref_" + o.id() + "\",\"amount\":" + amount + ",\"code\":\"refused\"}";
    }
    String deliver(String body) {
        String t = Long.toString(clock.instant().getEpochSecond());
        return webhooks.receive("t=" + t + ",v1=" + WebhookSignature.sign(WEBHOOK_SECRET, t, body), body);
    }
}
