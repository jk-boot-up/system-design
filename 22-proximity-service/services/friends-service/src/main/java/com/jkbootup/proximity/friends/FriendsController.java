package com.jkbootup.proximity.friends;

import com.jkbootup.proximity.friends.core.Geo;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class FriendsController {
    record TokenRequest(String user) {}
    record SharingView(String mode) {}
    record NearbyRequest(double lat, double lng) {}
    record Near(String user, double lat, double lng, long distanceMetres, boolean approximate, long at) {}

    private final Hub hub;
    private final FriendStore store;
    private final Tokens tokens;
    private final FriendsProperties props;

    FriendsController(Hub hub, FriendStore store, Tokens tokens, FriendsProperties props) {
        this.hub = hub;
        this.store = store;
        this.tokens = tokens;
        this.props = props;
    }

    @GetMapping("/friends")
    Map<String, Object> friends(@RequestHeader(value = "Authorization", required = false) String auth) { return Map.of("friends", new TreeSet<>(store.friendsOf(user(auth)))); }

    @PutMapping("/friends/{other}")
    Map<String, Object> link(@RequestHeader(value = "Authorization", required = false) String auth, @PathVariable String other) {
        String me = user(auth);
        if (!other.matches("[A-Za-z0-9_-]{1,64}")) throw new IllegalArgumentException("a user id has 1 to 64 letters, digits, - or _");
        if (me.equals(other)) throw new IllegalArgumentException("nobody can be their own friend");
        // The answer does not say whether the other person exists, only whether both agreed.
        return Map.of("user", other, "state", hub.link(me, other) ? "friends" : "asked");
    }

    @DeleteMapping("/friends/{other}")
    ResponseEntity<Void> unlink(@RequestHeader(value = "Authorization", required = false) String auth, @PathVariable String other) {
        hub.unlink(user(auth), other);
        return ResponseEntity.noContent().build();
    }

    /** A POST although it only reads: a position in the address would end up in access logs. */
    @PostMapping("/friends/nearby")
    List<Near> nearby(@RequestHeader(value = "Authorization", required = false) String auth, @RequestBody NearbyRequest at) {
        return hub.nearby(user(auth), new Geo.Spot(at.lat(), at.lng())).stream()
            .map(s -> new Near(s.friend(), s.position().spot().lat(), s.position().spot().lng(), Math.round(s.distance() / 10) * 10, s.position().approximate(), s.position().at())).toList();
    }

    @GetMapping("/me/sharing")
    SharingView sharing(@RequestHeader(value = "Authorization", required = false) String auth) { return new SharingView(store.sharing(user(auth)).mode().name()); }

    @PutMapping("/me/sharing")
    SharingView share(@RequestHeader(value = "Authorization", required = false) String auth, @RequestBody SharingView wanted) {
        String me = user(auth);
        FriendStore.Mode mode;
        try { mode = FriendStore.Mode.valueOf(String.valueOf(wanted.mode())); } catch (IllegalArgumentException e) { throw new IllegalArgumentException("mode must be EXACT, APPROXIMATE or OFF"); }
        return new SharingView(hub.share(me, mode).mode().name());
    }

    private String user(String auth) {
        return tokens.verify(auth != null && auth.startsWith("Bearer ") ? auth.substring(7) : null).orElseThrow(() -> new ApiException(401, "not-signed-in", "a valid bearer token is required"));
    }

    @PostMapping("/dev/token")
    Map<String, String> token(@RequestBody TokenRequest r) {
        if (!props.devTokens()) throw new ApiException(404, "not-found", "not found");
        return Map.of("token", tokens.issue(r.user()));
    }
}
