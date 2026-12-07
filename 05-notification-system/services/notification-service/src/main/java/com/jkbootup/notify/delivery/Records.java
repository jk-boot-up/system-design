package com.jkbootup.notify.delivery;

import com.jkbootup.notify.core.Channel;
import java.time.Instant;
import java.util.List;

public final class Records {
    private Records() {}

    public record Preferences(String userId, String email, String phone, String pushToken, boolean emailEnabled, boolean smsEnabled, boolean pushEnabled,
                              java.time.LocalTime quietStart, java.time.LocalTime quietEnd, String timeZone, List<String> optedOut) {
        public boolean enabled(Channel c) { return switch (c) { case EMAIL -> emailEnabled; case SMS -> smsEnabled; case PUSH -> pushEnabled; }; }

        public String address(Channel c) { return switch (c) { case EMAIL -> email; case SMS -> phone; case PUSH -> pushToken; }; }

        public static Preferences defaults(String userId) {
            return new Preferences(userId, null, null, null, true, true, true, null, null, "UTC", List.of());
        }
    }

    public record Template(String name, Channel channel, String subject, String body) {}

    public record Delivery(String id, String notificationId, String userId, Channel channel, String priority, String address, String subject, String body,
                           String status, String reason, int attempts, Instant nextAttemptAt, String provider, String providerMessageId, Instant sentAt) {}
}
