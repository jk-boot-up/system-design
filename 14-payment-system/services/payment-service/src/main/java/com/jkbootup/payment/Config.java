package com.jkbootup.payment;

import com.jkbootup.payment.core.Backoff;
import com.jkbootup.payment.core.Ids;
import com.jkbootup.payment.core.WebhookSignature;
import com.jkbootup.payment.provider.HttpProviderGateway;
import com.jkbootup.payment.provider.ProviderGateway;
import io.micrometer.core.instrument.MeterRegistry;
import java.security.SecureRandom;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Everything that is not decided by the core: the clock, randomness, and the provider at the other end. A missing secret stops the start. */
@Configuration
class Config {
    @Bean Clock clock() { return Clock.systemUTC(); }
    @Bean Ids ids(Clock clock) { return new Ids(clock, new SecureRandom()); }
    @Bean Backoff backoff(PaymentProperties p) { return new Backoff(p.recovery().base(), p.recovery().cap(), new SecureRandom()); }
    @Bean TransactionTemplate tx(PlatformTransactionManager manager) { return new TransactionTemplate(manager); }

    @Bean WebhookSignature webhookSignature(PaymentProperties p, Clock clock) {
        return new WebhookSignature(p.webhook().secrets(), p.webhook().tolerance(), clock);
    }

    @Bean ProviderGateway provider(PaymentProperties p, JsonMapper json, MeterRegistry meters) {
        return new HttpProviderGateway(p.provider().url(), p.provider().apiKey(), p.provider().timeout(), p.provider().maxConcurrent(), json, meters);
    }
}
