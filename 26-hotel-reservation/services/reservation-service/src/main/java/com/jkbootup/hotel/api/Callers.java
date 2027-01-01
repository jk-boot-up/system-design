package com.jkbootup.hotel.api;

import com.jkbootup.hotel.ApiException;
import com.jkbootup.hotel.core.Tokens;
import com.jkbootup.hotel.core.Tokens.Caller;
import com.jkbootup.hotel.core.Tokens.Role;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

/** Who is calling, and whether they may. */
@Component
class Callers {
    private final Tokens tokens;

    Callers(Tokens tokens) { this.tokens = tokens; }

    Caller any(HttpServletRequest req) {
        String h = req.getHeader("Authorization");
        if (h == null || !h.startsWith("Bearer ")) throw new ApiException(401, "UNAUTHENTICATED", "send a bearer token");
        return tokens.verify(h.substring(7).strip()).orElseThrow(() -> new ApiException(401, "UNAUTHENTICATED", "the token is not valid or has expired"));
    }

    void staff(HttpServletRequest req) {
        if (any(req).role() != Role.STAFF) throw new ApiException(403, "STAFF_ONLY", "this is for hotel staff");
    }
}
