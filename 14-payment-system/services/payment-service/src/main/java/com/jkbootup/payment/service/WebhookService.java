package com.jkbootup.payment.service;

import com.jkbootup.payment.core.WebhookSignature;
import com.jkbootup.payment.provider.ProviderGateway.Answer;
import com.jkbootup.payment.service.OutcomeApplier.Applied;
import com.jkbootup.payment.service.OutcomeApplier.Result;
import com.jkbootup.payment.service.OutcomeApplier.Source;
import com.jkbootup.payment.store.PaymentStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Takes events that arrive late, twice or in the wrong order. An event is read as a fact about one operation ("capture X succeeded"), never as a new
 * status for the payment. That is why order does not matter: a fact about an operation that is already resolved changes nothing.
 */
@Service
public class WebhookService {
    private final WebhookSignature signature;
    private final PaymentStore store;
    private final OutcomeApplier applier;
    private final PaymentService payments;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final Clock clock;
    private final MeterRegistry meters;

    public WebhookService(WebhookSignature signature, PaymentStore store, OutcomeApplier applier, PaymentService payments, TransactionTemplate tx, JsonMapper json, Clock clock, MeterRegistry meters) {
        this.signature = signature; this.store = store; this.applier = applier; this.payments = payments; this.tx = tx; this.json = json; this.clock = clock; this.meters = meters;
    }

    /** Returns what the event did, or "DUPLICATE". Any exception rolls back the event too, so that the provider's next delivery is not taken for a repeat. */
    public String receive(String header, String body) {
        if (!signature.valid(header, body)) {
            meters.counter("payment.webhooks", "outcome", "bad_signature").increment();
            throw new ApiException(401, "bad_signature", "the signature or its time is not valid");
        }
        Event e = parse(body);
        Applied[] applied = new Applied[1];
        String outcome = tx.execute(t -> {
            if (store.webhookSeen(e.id())) return "DUPLICATE";
            applied[0] = e.operation() == null || e.answer() == null ? new Applied(Result.UNMATCHED, Optional.empty()) : applier.apply(e.operation(), e.answer(), Source.WEBHOOK);
            // Two copies at the same moment: both pass the check above, one insert waits for the other and then finds its row. Applying is idempotent anyway.
            return store.insertWebhook(e.id(), e.type(), e.operation(), applied[0].result().name(), body, clock.instant()) ? applied[0].result().name() : "DUPLICATE";
        });
        meters.counter("payment.webhooks", "outcome", outcome.toLowerCase(java.util.Locale.ROOT)).increment();
        // An authorization that became known by webhook may have started a capture. It is stored; a thread of its own does it now, so that the provider gets its 200 quickly.
        if (applied[0] != null) applied[0].next().ifPresent(next -> Thread.startVirtualThread(() -> payments.drive(next, Source.API)));
        return outcome;
    }

    private record Event(String id, String type, UUID operation, Answer answer) {}

    private Event parse(String body) {
        try {
            JsonNode n = json.readTree(body);
            String id = n.path("id").asString(""), type = n.path("type").asString("");
            if (id.isBlank() || id.length() > 100 || type.isBlank()) throw new ApiException(400, "bad_event", "an event needs id and type");
            UUID operation = null;
            try { operation = UUID.fromString(n.path("operationKey").asString("")); } catch (IllegalArgumentException notOurs) { /* stays null: stored as UNMATCHED */ }
            Answer answer = type.endsWith(".succeeded") ? new Answer.Succeeded(n.path("providerRef").asString(""), n.path("amount").asLong(0))
                    : type.endsWith(".failed") ? new Answer.Failed(n.path("code").asString("unspecified")) : null;
            return new Event(id, type, operation, answer);
        } catch (JacksonException e) {
            throw new ApiException(400, "bad_event", "not a JSON event");
        }
    }
}
