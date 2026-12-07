package com.jkbootup.notify.delivery;

import com.jkbootup.notify.core.Channel;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Stand-in providers that log instead of calling SES, Twilio or FCM, so the whole pipeline runs without external accounts. Real
 * integrations implement {@link ChannelProvider} and are registered as beans; the dispatcher picks them up (several per channel = failover).
 * Each can be switched off (notify.simulate.email=false, ...) when a real provider bean for that channel is present.
 */
@Configuration
class LoggingProviders {
    private static final Logger log = LoggerFactory.getLogger("notify.simulated");

    private static ChannelProvider logging(Channel channel) {
        return new ChannelProvider() {
            public String name() { return "log-" + channel.name().toLowerCase(); }
            public Channel channel() { return channel; }
            public String send(Message m) {
                if (m.address() == null || m.address().isBlank()) throw new PermanentException("no address");
                log.info("[{}] to={} subject='{}' body='{}' deliveryId={}", channel, m.address(), m.subject(), m.body(), m.deliveryId());
                return "sim-" + UUID.randomUUID();
            }
        };
    }

    @Bean @ConditionalOnProperty(name = "notify.simulate.email", havingValue = "true", matchIfMissing = true) ChannelProvider simulatedEmail() { return logging(Channel.EMAIL); }
    @Bean @ConditionalOnProperty(name = "notify.simulate.sms", havingValue = "true", matchIfMissing = true) ChannelProvider simulatedSms() { return logging(Channel.SMS); }
    @Bean @ConditionalOnProperty(name = "notify.simulate.push", havingValue = "true", matchIfMissing = true) ChannelProvider simulatedPush() { return logging(Channel.PUSH); }
}
