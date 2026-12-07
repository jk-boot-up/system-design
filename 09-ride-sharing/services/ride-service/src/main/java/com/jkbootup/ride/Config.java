package com.jkbootup.ride;

import com.jkbootup.ride.core.TokenService;
import com.jkbootup.ride.geo.GeoIndex;
import com.jkbootup.ride.geo.RedisDirectory;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class Config {
    @Bean Clock clock() { return Clock.systemUTC(); }

    @Bean TokenService tokenService(RideProperties p, Clock clock) { return new TokenService(p.tokenSecret(), p.tokenTtl(), clock); }

    @Bean GeoIndex geoIndex(RedisDirectory dir, RideProperties p) { return new GeoIndex(dir, p.locationMaxAge().toMillis()); }
}
