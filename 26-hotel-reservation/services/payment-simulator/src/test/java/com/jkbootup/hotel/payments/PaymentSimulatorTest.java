package com.jkbootup.hotel.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.hotel.payments.Ledger.Status;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PaymentSimulatorTest {
    private final Ledger ledger = new Ledger(null);

    @Test void a_repeated_charge_takes_the_money_once() {
        var a = ledger.charge("r1:1", 42_000, "EUR", "pay_ok");
        assertThat(ledger.charge("r1:1", 42_000, "EUR", "pay_ok")).isEqualTo(a);
        assertThat(ledger.balance()).isEqualTo(42_000);
    }

    @Test void a_key_cannot_be_reused_for_another_amount() {
        ledger.charge("r1:1", 42_000, "EUR", "pay_ok");
        assertThatThrownBy(() -> ledger.charge("r1:1", 43_000, "EUR", "pay_ok")).isInstanceOf(Ledger.KeyReused.class);
    }

    @Test void a_voided_key_refuses_the_charge_that_arrives_late() {
        assertThat(ledger.voidKey("r1:1").status()).isEqualTo(Status.VOIDED);
        assertThat(ledger.charge("r1:1", 42_000, "EUR", "pay_ok").status()).isEqualTo(Status.VOIDED);
        assertThat(ledger.balance()).isZero();
    }

    @Test void a_void_after_the_charge_reports_the_charge() {
        ledger.charge("r1:1", 42_000, "EUR", "pay_ok");
        assertThat(ledger.voidKey("r1:1").status()).isEqualTo(Status.APPROVED);
    }

    @Test void a_refund_happens_once_and_never_exceeds_the_charge() {
        ledger.charge("r1:1", 42_000, "EUR", "pay_ok");
        assertThatThrownBy(() -> ledger.refund("r1:1", 42_001)).isInstanceOf(IllegalArgumentException.class);
        ledger.refund("r1:1", 30_000);
        ledger.refund("r1:1", 30_000);
        assertThat(ledger.balance()).isEqualTo(12_000);
        assertThat(ledger.refund("unknown", 1)).isEmpty();
    }

    @Test void a_restart_forgets_nothing_and_ignores_a_half_written_line(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("ledger.tsv");
        Ledger before = new Ledger(file);
        before.charge("r1:1", 42_000, "EUR", "pay_ok");
        before.charge("r2:1", 9_000, "EUR", "pay_declined");
        Files.writeString(file, "r3:1\t50", StandardOpenOption.APPEND);
        Ledger after = new Ledger(file);
        assertThat(after.balance()).isEqualTo(42_000);
        assertThat(after.find("r2:1").orElseThrow().status()).isEqualTo(Status.DECLINED);
        assertThat(after.find("r3:1")).isEmpty();
    }

    @Test void the_slow_token_charges_although_the_caller_gave_up() throws Exception {
        var server = PaymentSimulator.start(0, ledger, Duration.ofSeconds(5));
        try (HttpClient http = HttpClient.newHttpClient()) {
            URI base = URI.create("http://localhost:" + server.getAddress().getPort());
            var charge = HttpRequest.newBuilder(base.resolve("/charges")).timeout(Duration.ofMillis(700))
                    .POST(HttpRequest.BodyPublishers.ofString("key=r9:1&amountCents=100&currency=EUR&token=pay_slow")).build();
            assertThatThrownBy(() -> http.send(charge, HttpResponse.BodyHandlers.ofString())).isInstanceOf(HttpTimeoutException.class);
            var seen = http.send(HttpRequest.newBuilder(base.resolve("/charges/r9:1")).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(seen.statusCode()).isEqualTo(200);
            assertThat(seen.body()).contains("APPROVED");
            var bad = http.send(HttpRequest.newBuilder(base.resolve("/charges")).POST(HttpRequest.BodyPublishers.ofString("key=x")).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(bad.statusCode()).isEqualTo(400);
        } finally { server.stop(0); }
    }
}
