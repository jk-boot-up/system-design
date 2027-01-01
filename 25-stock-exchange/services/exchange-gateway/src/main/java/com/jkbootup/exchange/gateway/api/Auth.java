package com.jkbootup.exchange.gateway.api;

import com.jkbootup.exchange.gateway.GatewayProperties;
import com.jkbootup.exchange.gateway.core.Tokens;
import org.springframework.stereotype.Component;

import java.time.Clock;

@Component
public class Auth {
    private final Tokens tokens;
    private final Clock clock;

    public Auth(GatewayProperties p, Clock clock) {
        tokens = new Tokens(p.tokenSecret());
        this.clock = clock;
    }

    public String issue(Tokens.Caller c, long seconds) {
        return tokens.issue(c, clock.instant().getEpochSecond() + seconds);
    }

    public Tokens.Caller member(String header) {
        Tokens.Caller c = header != null && header.startsWith("Bearer ") ? tokens.check(header.substring(7), clock.instant().getEpochSecond()) : null;
        if (c == null) throw new ApiException(401, "UNAUTHENTICATED", "A valid bearer token is needed.");
        return c;
    }

    public void operator(String header) {
        if (!member(header).operator()) throw new ApiException(403, "FORBIDDEN", "Only an operator may do this.");
    }
}
