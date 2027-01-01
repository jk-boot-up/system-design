package com.jkbootup.hotel;

import com.jkbootup.hotel.core.Tokens;
import com.jkbootup.hotel.inventory.NightCounters;
import com.jkbootup.hotel.payments.HttpPayments;
import com.jkbootup.hotel.payments.Payments;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

@Configuration
class Config {
    @Bean Clock clock() { return Clock.systemUTC(); }

    @Bean Tokens tokens(HotelProperties p, Clock clock) { return new Tokens(p.tokenSecret(), p.tokenTtl(), clock); }

    @Bean NightCounters nightCounters(JdbcTemplate db) { return new NightCounters(db, NightCounters.REAL); }

    @Bean Payments payments(HotelProperties p, JsonMapper json) { return new HttpPayments(p.paymentsUrl(), p.paymentsTimeout(), json); }
}
