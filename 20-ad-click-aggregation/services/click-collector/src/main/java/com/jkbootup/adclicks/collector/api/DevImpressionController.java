package com.jkbootup.adclicks.collector.api;

import com.jkbootup.adclicks.collector.core.ImpressionToken;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Plays the ad server on a developer's computer. Off by default: whoever can call this can sign clicks. */
@RestController
@ConditionalOnProperty("collector.dev-impressions")
class DevImpressionController {
    record Request(String adId, long priceMicros, int count, long shownMsAgo) {}

    private final ImpressionToken.Signer signer;
    private final Clock clock;

    DevImpressionController(ImpressionToken.Signer signer, Clock clock) {
        this.signer = signer;
        this.clock = clock;
    }

    @PostMapping("/v1/dev/impressions")
    List<String> show(@RequestBody Request r) {
        if (r.adId() == null || r.count() < 1 || r.count() > 1_000) throw new Problems.BadRequest("adId and a count from 1 to 1000 are needed");
        try {
            return Stream.generate(() -> signer.sign(new ImpressionToken(r.adId(), UUID.randomUUID().toString(), clock.millis() - r.shownMsAgo(), r.priceMicros())))
                    .limit(r.count()).toList();
        } catch (IllegalArgumentException e) {
            throw new Problems.BadRequest(e.getMessage());
        }
    }
}
