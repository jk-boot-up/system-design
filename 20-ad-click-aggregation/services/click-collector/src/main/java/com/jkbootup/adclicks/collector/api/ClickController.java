package com.jkbootup.adclicks.collector.api;

import com.jkbootup.adclicks.collector.CollectorProperties;
import com.jkbootup.adclicks.collector.core.ClickEvent;
import com.jkbootup.adclicks.collector.core.ImpressionToken;
import com.jkbootup.adclicks.collector.core.Keyed;
import com.jkbootup.adclicks.collector.kafka.ClickLog;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ClickController {
    static final int MAX_BATCH = 500;

    record AppClick(String token, long clickedAt, String deviceId, String ip, String userAgent) {}

    record Batch(List<AppClick> clicks) {}

    record Refused(int index, String reason) {}

    record Receipt(int accepted, List<Refused> refused) {}

    private final ClickLog log;
    private final CollectorProperties settings;
    private final ImpressionToken.Signer signer;
    private final Keyed privacy;
    private final Clock clock;

    ClickController(ClickLog log, CollectorProperties settings, ImpressionToken.Signer signer, Clock clock) {
        this.log = log;
        this.settings = settings;
        this.signer = signer;
        this.privacy = new Keyed(settings.privacySecret());
        this.clock = clock;
    }

    /** The link of an ad on a web page. The person goes to the shop in every case; only the wait for the log is limited. */
    @GetMapping("/c/{token}")
    ResponseEntity<Void> follow(@PathVariable String token, @CookieValue(name = "did", required = false) String cookie,
                                @RequestHeader(name = "User-Agent", defaultValue = "") String agent, HttpServletRequest request) throws InterruptedException {
        ImpressionToken t = signer.verify(token).orElseThrow(() -> new Problems.BadRequest("this is not a link of ours"));
        long now = clock.millis();
        String ip = request.getRemoteAddr();
        // Without a cookie, address and browser stand in for the device, so a program that throws cookies away is still one device.
        String device = cookie == null || cookie.isBlank() ? ip + "|" + agent : cookie;
        CompletableFuture<Void> safe = log.writeOrKeep(event(t, device, ip, agent, now, now));
        try {
            safe.get(settings.redirectWait().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // Still on its way. The callback puts it on the disk if Kafka does not take it.
        } catch (ExecutionException e) {
            throw new IllegalStateException("the click could be saved neither in Kafka nor on the disk", e.getCause());
        }
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(settings.landingUrl() + t.adId()))
                .cacheControl(CacheControl.noStore()).build();
    }

    /**
     * Clicks from apps and partners, sent in groups and often late. All or nothing: if one click cannot be saved the answer is 503 and the
     * sender repeats the whole group, which is safe because the impression is the idempotency key.
     */
    @PostMapping("/v1/clicks")
    ResponseEntity<Receipt> receive(@RequestHeader(name = "X-Api-Key", required = false) String key, @RequestBody Batch batch) throws InterruptedException {
        if (!isPartner(key)) throw new Problems.Unauthorized();
        if (batch.clicks() == null || batch.clicks().isEmpty() || batch.clicks().size() > MAX_BATCH) {
            throw new Problems.BadRequest("a group has 1 to " + MAX_BATCH + " clicks");
        }
        long now = clock.millis();
        List<ClickEvent> good = new ArrayList<>();
        List<Refused> refused = new ArrayList<>();
        for (int i = 0; i < batch.clicks().size(); i++) {
            AppClick c = batch.clicks().get(i);
            Optional<ImpressionToken> t = c == null ? Optional.empty() : signer.verify(c.token());
            if (t.isEmpty()) refused.add(new Refused(i, "BAD_TOKEN"));
            else if (blank(c.deviceId()) || blank(c.ip()) || c.clickedAt() <= 0) refused.add(new Refused(i, "INCOMPLETE"));
            else good.add(event(t.get(), c.deviceId(), c.ip(), c.userAgent() == null ? "" : c.userAgent(), c.clickedAt(), now));
        }
        try {
            CompletableFuture.allOf(good.stream().map(log::write).toArray(CompletableFuture[]::new))
                    .get(settings.deliveryTimeout().toMillis() + 1_000, TimeUnit.MILLISECONDS);
        } catch (ExecutionException | TimeoutException e) {
            throw new Problems.LogUnavailable();
        }
        return ResponseEntity.accepted().body(new Receipt(good.size(), refused));
    }

    private ClickEvent event(ImpressionToken t, String device, String ip, String agent, long clickedAt, long receivedAt) {
        return new ClickEvent(t.impressionId(), t.adId(), privacy.pseudonym(device), privacy.pseudonym(ip), agent.length() > 120 ? agent.substring(0, 120) : agent,
                t.issuedAt(), clickedAt, receivedAt, t.priceMicros());
    }

    /** Compares with every key, so the time taken does not tell which one was nearly right. */
    private boolean isPartner(String key) {
        if (key == null) return false;
        byte[] given = key.getBytes(StandardCharsets.UTF_8);
        boolean found = false;
        for (String p : settings.partners()) found |= MessageDigest.isEqual(given, p.substring(p.indexOf(':') + 1).getBytes(StandardCharsets.UTF_8));
        return found;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank() || s.length() > 200;
    }
}
