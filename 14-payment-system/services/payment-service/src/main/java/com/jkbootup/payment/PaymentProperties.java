package com.jkbootup.payment;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("payment")
public record PaymentProperties(String operatorKey, Provider provider, Webhook webhook, Recovery recovery, Outbox outbox, Ledger ledger, Reconciliation reconciliation) {
    public record Provider(String url, String apiKey, Duration timeout, int maxConcurrent) {}
    public record Webhook(List<String> secrets, Duration tolerance) {}
    public record Recovery(boolean enabled, Duration interval, Duration firstAttemptAfter, Duration base, Duration cap, int maxAttempts, Duration authorizationExpires, int batch) {}
    public record Outbox(boolean enabled, Duration interval, int batch, String topic, String bootstrapServers) {}
    public record Ledger(Duration checkpointInterval) {}
    public record Reconciliation(String cron, Duration cutoffGrace) {}
}
