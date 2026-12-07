package com.jkbootup.booking;

import com.jkbootup.booking.core.PaymentGateway;
import com.jkbootup.booking.core.SimulatedPayments;
import com.jkbootup.booking.core.TokenService;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class Config {
    @Bean Clock clock() { return Clock.systemUTC(); }

    @Bean TokenService tokenService(BookingProperties p, Clock clock) { return new TokenService(p.tokenSecret(), p.tokenTtl(), clock); }

    /** Stands in for a real payment provider (see ADR 0005). */
    @Bean PaymentGateway payments() { return new SimulatedPayments(); }
}
