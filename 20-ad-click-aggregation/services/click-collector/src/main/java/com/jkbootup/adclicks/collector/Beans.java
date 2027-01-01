package com.jkbootup.adclicks.collector;

import com.jkbootup.adclicks.collector.core.ImpressionToken;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class Beans {
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    ImpressionToken.Signer signer(CollectorProperties settings) {
        return new ImpressionToken.Signer(settings.tokenSecrets());
    }
}
