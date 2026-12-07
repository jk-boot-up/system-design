package com.jkbootup.notify.api;

import com.jkbootup.notify.NotifyProperties;
import com.jkbootup.notify.api.NotificationService.ApiException;
import com.jkbootup.notify.api.NotificationService.Result;
import com.jkbootup.notify.delivery.Records.Delivery;
import com.jkbootup.notify.delivery.Records.Preferences;
import com.jkbootup.notify.delivery.Store;
import java.net.URI;
import java.time.Clock;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class NotificationController {
    record SendRequest(String userId, String template, Map<String, String> params, String priority, Set<String> channels) {}
    record DeliveryView(String id, String channel, String status, String reason, int attempts, String provider, java.time.Instant nextAttemptAt, java.time.Instant sentAt) {}
    record NotificationView(String id, String userId, String priority, boolean replayed, List<DeliveryView> deliveries) {}
    record PreferencesBody(String email, String phone, String pushToken, Boolean emailEnabled, Boolean smsEnabled, Boolean pushEnabled,
                           String quietStart, String quietEnd, String timeZone, List<String> optedOut) {}

    private final NotificationService service;
    private final Store store;
    private final Clock clock;

    NotificationController(NotificationService service, Store store, Clock clock) {
        this.service = service;
        this.store = store;
        this.clock = clock;
    }

    @PostMapping("/notifications")
    ResponseEntity<NotificationView> send(@RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody SendRequest r) {
        Result res = service.create(key, r.userId(), r.template(), r.params(), r.priority(), r.channels());
        return ResponseEntity.status(res.replayed() ? HttpStatus.OK : HttpStatus.ACCEPTED).location(URI.create("/api/v1/notifications/" + res.id())).body(view(res));
    }

    @GetMapping("/notifications/{id}")
    NotificationView get(@PathVariable String id) { return view(service.get(id, false)); }

    @GetMapping("/deliveries")
    List<DeliveryView> byStatus(@RequestParam String status, @RequestParam(defaultValue = "100") int limit) {
        if (!Set.of("PENDING", "SENDING", "SENT", "FAILED", "DEAD", "SUPPRESSED").contains(status)) throw new ApiException(400, "INVALID_STATUS", "unknown status");
        return store.byStatus(status, Math.max(1, Math.min(limit, 500))).stream().map(NotificationController::view).toList();
    }

    @PostMapping("/deliveries/{id}/retry")
    ResponseEntity<Void> retry(@PathVariable String id) {
        try { java.util.UUID.fromString(id); } catch (IllegalArgumentException e) { throw new ApiException(404, "DELIVERY_NOT_FOUND", "no such delivery"); }
        if (!store.requeue(id, clock.instant())) throw new ApiException(409, "NOT_RETRYABLE", "only DEAD or FAILED deliveries can be retried");
        return ResponseEntity.accepted().build();
    }

    @GetMapping("/users/{userId}/preferences")
    Preferences getPreferences(@PathVariable String userId) { return store.preferences(userId); }

    @PutMapping("/users/{userId}/preferences")
    Preferences putPreferences(@PathVariable String userId, @RequestBody PreferencesBody b) {
        try {
            LocalTime qs = b.quietStart() == null ? null : LocalTime.parse(b.quietStart()), qe = b.quietEnd() == null ? null : LocalTime.parse(b.quietEnd());
            if ((qs == null) != (qe == null)) throw new ApiException(400, "INVALID_QUIET_HOURS", "give both quietStart and quietEnd, or neither");
            String zone = b.timeZone() == null ? "UTC" : ZoneId.of(b.timeZone()).getId();
            var p = new Preferences(userId, b.email(), b.phone(), b.pushToken(), b.emailEnabled() == null || b.emailEnabled(), b.smsEnabled() == null || b.smsEnabled(),
                    b.pushEnabled() == null || b.pushEnabled(), qs, qe, zone, b.optedOut() == null ? List.of() : b.optedOut());
            store.savePreferences(p, clock.instant());
            return p;
        } catch (java.time.DateTimeException e) {
            throw new ApiException(400, "INVALID_PREFERENCES", "quiet hours are HH:mm and timeZone an IANA zone id");
        }
    }

    private static NotificationView view(Result r) {
        return new NotificationView(r.id(), r.userId(), r.priority(), r.replayed(), r.deliveries().stream().map(NotificationController::view).toList());
    }

    private static DeliveryView view(Delivery d) {
        return new DeliveryView(d.id(), d.channel().name(), d.status(), d.reason(), d.attempts(), d.provider(), d.nextAttemptAt(), d.sentAt());
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> api(ApiException e) { return problem(e.status, e.code, e.getMessage()); }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> unreadable(Exception e) { return problem(400, "INVALID_REQUEST", "the request body is missing or not valid JSON for this endpoint"); }

    private static ResponseEntity<ProblemDetail> problem(int status, String code, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), detail);
        p.setTitle(code);
        p.setProperty("code", code);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(p);
    }
}
