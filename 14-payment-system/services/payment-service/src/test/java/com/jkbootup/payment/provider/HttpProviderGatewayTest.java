package com.jkbootup.payment.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.payment.core.OperationType;
import com.jkbootup.payment.provider.ProviderGateway.Answer;
import com.jkbootup.payment.provider.ProviderGateway.Command;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** A real HTTP server that behaves badly. What matters: only a certain answer counts as one, everything else is Unknown. */
class HttpProviderGatewayTest {
    private HttpServer server;
    private volatile int status = 200;
    private volatile String body = "{\"status\":\"succeeded\",\"providerRef\":\"ch_1\",\"amount\":500}";
    private volatile CountDownLatch hold;
    private final AtomicReference<String> key = new AtomicReference<>();
    private final Command command = new Command(new UUID(1, 2), OperationType.AUTHORIZE, 500, "EUR", "tok_abcdefgh", null);

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", x -> {
            key.set(x.getRequestHeaders().getFirst("Idempotency-Key"));
            try { if (hold != null) hold.await(); } catch (InterruptedException e) { return; }
            byte[] b = body.getBytes();
            x.sendResponseHeaders(status, b.length);
            x.getResponseBody().write(b);
            x.close();
        });
        server.start();
    }
    @AfterEach void stop() { if (hold != null) hold.countDown(); server.stop(0); }

    private HttpProviderGateway gateway(int places) {
        return new HttpProviderGateway("http://127.0.0.1:" + server.getAddress().getPort(), "test-key", Duration.ofMillis(400), places, JsonMapper.builder().build(), new SimpleMeterRegistry());
    }

    @Test void certainAnswersAndTheOperationIdAsKey() {
        assertThat(gateway(4).execute(command)).isEqualTo(new Answer.Succeeded("ch_1", 500));
        assertThat(key.get()).isEqualTo(command.operationId().toString());
        body = "{\"status\":\"failed\",\"code\":\"card_declined\"}";
        assertThat(gateway(4).execute(command)).isEqualTo(new Answer.Failed("card_declined"));
    }

    @Test void errorsAndNonsenseAreUnknownAndNeverFailed() {
        for (int s : new int[] {400, 401, 404, 409, 429, 500, 503}) { status = s; assertThat(gateway(4).execute(command)).isEqualTo(new Answer.Unknown("http_" + s)); }
        status = 200;
        for (String b : new String[] {"", "<html>", "{}", "{\"status\":\"maybe\"}"}) { body = b; assertThat(gateway(4).execute(command)).isInstanceOf(Answer.Unknown.class); }
    }

    @Test void aSlowAnswerIsUnknownAfterTheTimeLimit() {
        hold = new CountDownLatch(1);
        assertThat(gateway(4).execute(command)).isEqualTo(new Answer.Unknown("timeout"));
    }

    @Test void nobodyListening() {
        var g = gateway(4);
        server.stop(0);
        assertThat(g.execute(command)).isInstanceOf(Answer.Unknown.class);
    }

    @Test void whenAllPlacesAreTakenTheNextCallDoesNotWait() throws Exception {
        hold = new CountDownLatch(1);
        var g = gateway(1);
        Thread slow = Thread.startVirtualThread(() -> g.execute(command));
        while (key.get() == null) Thread.sleep(5);
        long start = System.nanoTime();
        assertThat(g.execute(command)).isEqualTo(new Answer.Unknown("no_free_place"));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(200));
        slow.join();
    }

    @Test void onlyALookupMaySayNeverSeen() {
        status = 404;
        assertThat(gateway(4).lookup(command.operationId())).isEqualTo(new Answer.NeverSeen());
        assertThat(gateway(4).execute(command)).isEqualTo(new Answer.Unknown("http_404"));
    }

    @Test void aReportThatWasCutOffIsRefused() {
        String head = "provider_ref,operation_key,type,gross_minor,fee_minor,currency\n", line = "cap_1," + new UUID(0, 1) + ",CAPTURE,500,16,EUR\n";
        body = head + line + "end,1\n";
        assertThat(gateway(4).settlementReport(LocalDate.of(2026, 12, 1))).hasSize(1);
        for (String broken : new String[] {head + line, head + line + line + "end,3\n", "", head + "cap_1,x,CAPTURE,abc,0,EUR\nend,1\n"}) {
            body = broken;
            assertThatThrownBy(() -> gateway(4).settlementReport(LocalDate.of(2026, 12, 1))).isInstanceOf(ProviderGateway.ReportUnavailable.class);
        }
    }
}
