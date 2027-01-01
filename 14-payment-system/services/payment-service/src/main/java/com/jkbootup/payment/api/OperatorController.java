package com.jkbootup.payment.api;

import com.jkbootup.payment.core.Fingerprint;
import com.jkbootup.payment.core.Ids;
import com.jkbootup.payment.service.ApiException;
import com.jkbootup.payment.service.ReconciliationService;
import com.jkbootup.payment.store.LedgerStore;
import com.jkbootup.payment.store.PaymentStore;
import com.jkbootup.payment.store.PaymentStore.Merchant;
import com.jkbootup.payment.store.ReconciliationStore;
import jakarta.servlet.http.HttpServletRequest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** For the people who run the system: merchants, books, reconciliation. In production this path is reachable from the internal network only. */
@RestController
@RequestMapping("/v1/operator")
class OperatorController {
    record CreateMerchant(String name, Integer feeBps, Long feeFixed) {}
    record MerchantCreated(UUID id, String name, String apiKey) {}
    record RunRequest(LocalDate date) {}
    record Resolve(ReconciliationService.Target target, String note) {}
    record Audit(boolean ok, List<LedgerStore.Check> checks, List<LedgerStore.Balance> accounts) {}

    private final Access access;
    private final PaymentStore store;
    private final LedgerStore ledger;
    private final ReconciliationService reconciliation;
    private final ReconciliationStore reconciliationStore;
    private final Ids ids;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    OperatorController(Access access, PaymentStore store, LedgerStore ledger, ReconciliationService reconciliation, ReconciliationStore reconciliationStore, Ids ids, Clock clock) {
        this.access = access; this.store = store; this.ledger = ledger; this.reconciliation = reconciliation; this.reconciliationStore = reconciliationStore; this.ids = ids; this.clock = clock;
    }

    @PostMapping("/merchants")
    @ResponseStatus(HttpStatus.CREATED)
    MerchantCreated create(HttpServletRequest http, @RequestBody CreateMerchant r) {
        access.operator(http);
        int bps = r.feeBps() == null ? 290 : r.feeBps();
        long fixed = r.feeFixed() == null ? 30 : r.feeFixed();
        if (r.name() == null || r.name().isBlank() || r.name().length() > 100 || bps < 0 || bps > 3000 || fixed < 0) throw new ApiException(422, "invalid_request", "name, feeBps 0..3000, feeFixed >= 0");
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String key = "sk_" + Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        Merchant m = new Merchant(ids.next(), r.name(), bps, fixed);
        store.createMerchant(m, Fingerprint.sha256(key), clock.instant());
        return new MerchantCreated(m.id(), m.name(), key);
    }

    @GetMapping("/audit")
    Audit audit(HttpServletRequest http) {
        access.operator(http);
        var checks = ledger.audit();
        return new Audit(checks.stream().allMatch(LedgerStore.Check::ok), checks, ledger.platformBalances());
    }

    @PostMapping("/reconciliations")
    ReconciliationStore.Run reconcile(HttpServletRequest http, @RequestBody RunRequest r) {
        access.operator(http);
        if (r.date() == null) throw new ApiException(422, "invalid_request", "date is needed");
        return reconciliation.run(r.date());
    }

    @GetMapping("/breaks")
    List<ReconciliationStore.Break> breaks(HttpServletRequest http) { access.operator(http); return reconciliationStore.open(); }

    @PostMapping("/breaks/{id}/resolve")
    ReconciliationStore.Break resolve(HttpServletRequest http, @PathVariable UUID id, @RequestBody Resolve r) {
        access.operator(http);
        if (r.target() == null || r.note() == null || r.note().isBlank()) throw new ApiException(422, "invalid_request", "target and a note that says why are needed");
        return reconciliation.resolve(id, r.target(), r.note());
    }

    @GetMapping("/waiting")
    Map<String, Object> waiting(HttpServletRequest http) {
        access.operator(http);
        return Map.of("operations", store.waiting(clock.instant()), "outboxAgeMs", store.outboxAgeMillis(clock.instant()));
    }
}
