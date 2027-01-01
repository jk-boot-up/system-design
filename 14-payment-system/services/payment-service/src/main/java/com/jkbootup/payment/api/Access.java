package com.jkbootup.payment.api;

import com.jkbootup.payment.PaymentProperties;
import com.jkbootup.payment.core.Fingerprint;
import com.jkbootup.payment.service.ApiException;
import com.jkbootup.payment.store.PaymentStore;
import com.jkbootup.payment.store.PaymentStore.Merchant;
import jakarta.servlet.http.HttpServletRequest;
import java.security.MessageDigest;
import org.springframework.stereotype.Component;

/** Who is calling. Keys are compared as SHA-256 hashes; a 256-bit random key needs no slow password hash. */
@Component
class Access {
    private final PaymentStore store;
    private final byte[] operatorHash;

    Access(PaymentStore store, PaymentProperties props) {
        if (props.operatorKey() == null || props.operatorKey().length() < 24) throw new IllegalStateException("PAYMENT_OPERATOR_KEY needs at least 24 characters");
        this.store = store;
        this.operatorHash = Fingerprint.sha256(props.operatorKey());
    }

    Merchant merchant(HttpServletRequest r) {
        return store.merchantByKey(Fingerprint.sha256(bearer(r))).orElseThrow(() -> new ApiException(401, "unauthenticated", "a valid merchant key is needed"));
    }

    void operator(HttpServletRequest r) {
        if (!MessageDigest.isEqual(operatorHash, Fingerprint.sha256(bearer(r)))) throw new ApiException(401, "unauthenticated", "the operator key is needed");
    }

    private static String bearer(HttpServletRequest r) {
        String h = r.getHeader("Authorization");
        return h != null && h.startsWith("Bearer ") ? h.substring(7).strip() : "";
    }
}
