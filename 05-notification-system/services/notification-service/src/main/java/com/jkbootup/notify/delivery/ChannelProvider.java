package com.jkbootup.notify.delivery;

import com.jkbootup.notify.core.Channel;

/** An outbound integration (SES, Twilio, FCM, ...). The delivery id is passed so the provider can de-duplicate a retried send. */
public interface ChannelProvider {
    record Message(String deliveryId, Channel channel, String address, String subject, String body) {}

    /** Retry later: timeout, 5xx, throttled. */
    class RetryableException extends RuntimeException {
        public RetryableException(String message) { super(message); }
        public RetryableException(String message, Throwable cause) { super(message, cause); }
    }

    /** Never retry: invalid address, rejected content, unsubscribed. */
    class PermanentException extends RuntimeException {
        public PermanentException(String message) { super(message); }
    }

    String name();

    Channel channel();

    /** @return the provider's message id */
    String send(Message message);
}
