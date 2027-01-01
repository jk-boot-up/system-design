package com.jkbootup.hotel.api;

import com.jkbootup.hotel.ApiException;
import com.jkbootup.hotel.core.Tokens;
import com.jkbootup.hotel.core.Tokens.Caller;
import com.jkbootup.hotel.core.Tokens.Role;
import com.jkbootup.hotel.inventory.Strategy;
import com.jkbootup.hotel.lab.RaceLab;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Local use only: without hotel.dev-mode these addresses do not exist. */
@RestController
@RequestMapping("/api/v1/dev")
@ConditionalOnProperty(name = "hotel.dev-mode", havingValue = "true")
class DevController {
    record TokenRequest(String name, Role role) {}
    record RaceRequest(Strategy strategy, int rooms, int racers, int nights) {}

    private final Tokens tokens;
    private final RaceLab lab;

    DevController(Tokens tokens, RaceLab lab) { this.tokens = tokens; this.lab = lab; }

    @PostMapping("/token")
    Map<String, String> token(@RequestBody TokenRequest r) {
        if (r.name == null || !Tokens.NAME.matcher(r.name).matches()) throw new ApiException(400, "INVALID_NAME", "1 to 64 letters, digits or . _ @ -");
        return Map.of("token", tokens.issue(new Caller(r.name, r.role == null ? Role.GUEST : r.role)));
    }

    @PostMapping("/race")
    RaceLab.Result race(@RequestBody RaceRequest r) throws InterruptedException {
        if (r.strategy == null || r.rooms < 1 || r.rooms > 1_000_000 || r.racers < 1 || r.racers > 20_000 || r.nights < 1 || r.nights > 30) throw new ApiException(400, "INVALID_RACE", "a strategy, 1 or more rooms, up to 20000 racers and 30 nights");
        return lab.race(r.strategy, r.rooms, r.racers, r.nights);
    }
}
