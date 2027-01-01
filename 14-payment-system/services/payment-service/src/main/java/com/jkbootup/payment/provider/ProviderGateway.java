package com.jkbootup.payment.provider;

import com.jkbootup.payment.core.OperationType;
import com.jkbootup.payment.core.Reconciler;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** The card provider as this service sees it. */
public interface ProviderGateway {

    /** What we ask for. The operation id travels as the provider's idempotency key: sending the same command again must not move money again. */
    record Command(UUID operationId, OperationType type, long amount, String currency, String cardToken, String chargeRef) {}

    /**
     * Two certain answers and one honest one. {@code Unknown} covers every timeout, broken connection and 5xx: the provider may or may not have done
     * it. Treating it as "failed" is how shoppers get charged for orders that do not exist.
     */
    sealed interface Answer {
        record Succeeded(String providerRef, long amount) implements Answer {}
        record Failed(String code) implements Answer {}
        record Unknown(String why) implements Answer {}
        /** Only from {@link #lookup}: the provider has never seen this key. */
        record NeverSeen() implements Answer {}
    }

    Answer execute(Command command);

    /** Asks what became of an operation without starting it. */
    Answer lookup(UUID operationId);

    List<Reconciler.Row> settlementReport(LocalDate day);

    /** The report could not be fetched or read. */
    final class ReportUnavailable extends RuntimeException {
        public ReportUnavailable(String message, Throwable cause) { super(message, cause); }
    }
}
