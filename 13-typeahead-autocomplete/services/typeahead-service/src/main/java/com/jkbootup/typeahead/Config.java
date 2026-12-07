package com.jkbootup.typeahead;

import com.jkbootup.typeahead.core.TokenService;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class Config {
    @Bean Clock clock() { return Clock.systemUTC(); }

    @Bean TokenService tokenService(TypeaheadProperties p, Clock clock) { return new TokenService(p.tokenSecret(), p.tokenTtl(), clock); }
}
