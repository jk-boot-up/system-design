package com.jkbootup.notify.api;

import com.jkbootup.notify.NotifyProperties;
import com.jkbootup.notify.core.Channel;
import com.jkbootup.notify.core.QuietHours;
import com.jkbootup.notify.core.TemplateRenderer;
import com.jkbootup.notify.delivery.Records.Delivery;
import com.jkbootup.notify.delivery.Records.Preferences;
import com.jkbootup.notify.delivery.Records.Template;
import com.jkbootup.notify.delivery.Store;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Service
public class NotificationService {
    public static class ApiException extends RuntimeException {
        public final int status;
        public final String code;
        public ApiException(int status, String code, String message) { super(message); this.status = status; this.code = code; }
    }

    public record Result(String id, String userId, String template, String priority, List<Delivery> deliveries, boolean replayed) {}

    private static final Pattern USER = Pattern.compile("[A-Za-z0-9._:@-]{1,128}");
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{8,128}");

    private final Store store;
    private final NotifyProperties props;
    private final Clock clock;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    public NotificationService(Store store, NotifyProperties props, Clock clock, ObjectMapper json, TransactionTemplate tx) {
        this.tx = tx;
        this.store = store;
        this.props = props;
        this.clock = clock;
        this.json = json;
    }

    public Result create(String idempotencyKey, String userId, String template, Map<String, String> params, String priority, Set<String> channels) {
        if (idempotencyKey == null || !KEY.matcher(idempotencyKey).matches()) throw new ApiException(400, "INVALID_IDEMPOTENCY_KEY", "Idempotency-Key header is required (8-128 characters of A-Z a-z 0-9 . _ : -)");
        if (userId == null || !USER.matcher(userId).matches()) throw new ApiException(400, "INVALID_USER", "userId is required (1-128 characters)");
        if (template == null || template.isBlank()) throw new ApiException(400, "INVALID_TEMPLATE", "template is required");
        Map<String, String> p = params == null ? Map.of() : params;
        if (p.size() > 20 || p.values().stream().anyMatch(v -> v == null || v.length() > 1000)) throw new ApiException(400, "INVALID_PARAMS", "at most 20 parameters of at most 1000 characters");
        String prio = priority == null ? "NORMAL" : priority;
        if (!prio.equals("NORMAL") && !prio.equals("CRITICAL")) throw new ApiException(400, "INVALID_PRIORITY", "priority is NORMAL or CRITICAL");
        Set<Channel> wanted = parseChannels(channels);
        String hash = hash(userId, template, prio, new TreeMap<>(p), new TreeSet<>(channels == null ? Set.of() : channels));

        var existing = store.notificationByKey(idempotencyKey);
        if (existing.isPresent()) return replay(existing.get(), hash);
        try {
            return tx.execute(status -> createNew(idempotencyKey, userId, template, p, prio, wanted, hash));
        } catch (DuplicateKey race) {
            return replay(store.notificationByKey(idempotencyKey).orElseThrow(), hash);
        }
    }

    private static final class DuplicateKey extends RuntimeException {
        DuplicateKey() { super(null, null, false, false); }
    }

    private Result replay(Store.NotificationRow row, String hash) {
        if (!row.requestHash().equals(hash)) throw new ApiException(422, "IDEMPOTENCY_KEY_REUSED", "this Idempotency-Key was used with a different request");
        return get(row.id(), true);
    }

    public Result get(String id, boolean replayed) {
        try { UUID.fromString(id); } catch (IllegalArgumentException e) { throw new ApiException(404, "NOTIFICATION_NOT_FOUND", "no such notification"); }
        String user = store.userOf(id).orElseThrow(() -> new ApiException(404, "NOTIFICATION_NOT_FOUND", "no such notification"));
        var deliveries = store.deliveriesOf(id);
        return new Result(id, user, null, deliveries.isEmpty() ? null : deliveries.get(0).priority(), deliveries, replayed);
    }

    Result createNew(String key, String userId, String template, Map<String, String> params, String priority, Set<Channel> wanted, String hash) {
        List<Template> templates = store.templates(template);
        if (templates.isEmpty()) throw new ApiException(404, "UNKNOWN_TEMPLATE", "no template named " + template);
        Instant now = clock.instant();
        Preferences prefs = store.preferences(userId);
        String id = UUID.randomUUID().toString();
        if (!store.insertNotification(id, userId, template, json.writeValueAsString(params), priority, key, hash, now)) throw new DuplicateKey();

        boolean critical = priority.equals("CRITICAL");
        QuietHours quiet = new QuietHours(prefs.quietStart(), prefs.quietEnd(), ZoneId.of(prefs.timeZone()));
        int created = 0;
        for (Template t : templates) {
            if (!wanted.isEmpty() && !wanted.contains(t.channel())) continue;
            created++;
            String reason = null;
            if (!prefs.enabled(t.channel())) reason = "CHANNEL_DISABLED";
            else if (prefs.address(t.channel()) == null) reason = "NO_ADDRESS";
            else if (!critical && prefs.optedOut().contains(template)) reason = "OPTED_OUT";
            else if (!critical && store.recentCount(userId, t.channel(), now.minus(Duration.ofHours(1))) >= props.ratePerUserPerHour()) reason = "RATE_LIMITED";
            String subject = "", body = "";
            Instant next = now;
            if (reason == null) {
                try {
                    subject = TemplateRenderer.render(t.subject(), params, t.channel());
                    body = TemplateRenderer.render(t.body(), params, t.channel());
                } catch (TemplateRenderer.MissingParameterException e) {
                    throw new ApiException(400, "MISSING_PARAM", e.getMessage());
                }
                if (!critical) next = quiet.nextAllowed(now);
            }
            store.insertDelivery(UUID.randomUUID().toString(), id, userId, t.channel(), priority, prefs.address(t.channel()), subject, body,
                    reason == null ? "PENDING" : "SUPPRESSED", reason, next, now);
        }
        if (created == 0) throw new ApiException(400, "NO_MATCHING_CHANNEL", "the template has no content for the requested channels");
        return new Result(id, userId, template, priority, store.deliveriesOf(id), false);
    }

    private static Set<Channel> parseChannels(Set<String> names) {
        Set<Channel> out = new TreeSet<>();
        if (names == null) return out;
        for (String n : names) {
            try { out.add(Channel.valueOf(n.toUpperCase())); }
            catch (IllegalArgumentException e) { throw new ApiException(400, "INVALID_CHANNEL", "channels are EMAIL, SMS, PUSH"); }
        }
        return out;
    }

    private String hash(Object... parts) {
        try {
            StringBuilder sb = new StringBuilder();
            for (Object o : parts) sb.append(json.writeValueAsString(o)).append('\n');
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
