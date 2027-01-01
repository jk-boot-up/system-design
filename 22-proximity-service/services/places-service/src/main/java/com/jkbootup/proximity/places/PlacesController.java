package com.jkbootup.proximity.places;

import com.jkbootup.proximity.geo.Answer;
import com.jkbootup.proximity.geo.LatLng;
import com.jkbootup.proximity.geo.Query;
import com.jkbootup.proximity.geo.SpatialIndex;
import com.jkbootup.proximity.world.World;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class PlacesController {
    record Found(Place place, long distanceMetres) {}
    /** {@code matched} counts everything inside the circle, also what the limit cut off; null when nobody asked for it. {@code partial}: some names could not be read. */
    record Result(Integer matched, boolean partial, List<Found> places) {}
    record TokenRequest(String user) {}

    private final PlaceStore store;
    private final SpatialIndex index;
    private final Details details;
    private final IndexFeed feed;
    private final Tokens tokens;
    private final PlacesProperties props;
    private final Timer search;
    private final DistributionSummary checked;

    PlacesController(PlaceStore store, SpatialIndex index, Details details, IndexFeed feed, Tokens tokens, PlacesProperties props, MeterRegistry metrics) {
        this.store = store;
        this.index = index;
        this.details = details;
        this.feed = feed;
        this.tokens = tokens;
        this.props = props;
        this.search = metrics.timer("places.search", "index", index.name());
        this.checked = metrics.summary("places.search.checked", "index", index.name());
    }

    @GetMapping("/places/nearby")
    ResponseEntity<Result> nearby(@RequestParam double lat, @RequestParam double lng, @RequestParam(defaultValue = "1000") double radius,
                                  @RequestParam(required = false) String category, @RequestParam(defaultValue = "20") int limit, @RequestParam(defaultValue = "false") boolean count) {
        // Without the count the search may stop once the nearest 20 are certain. In a dense city that is 47 places to check and not 18,004.
        return answer(query(lat, lng, radius, category, limit, props), count ? index::within : index::nearest, count);
    }

    @GetMapping("/places/nearest")
    ResponseEntity<Result> nearest(@RequestParam double lat, @RequestParam double lng, @RequestParam(required = false) String category, @RequestParam(defaultValue = "10") int limit) {
        return answer(query(lat, lng, props.maxRadiusMetres(), category, limit, props), index::nearest, false);
    }

    static Query query(double lat, double lng, double radius, String category, int limit, PlacesProperties props) {
        if (!(radius >= 1 && radius <= props.maxRadiusMetres())) throw new IllegalArgumentException("radius must be between 1 and " + Math.round(props.maxRadiusMetres()) + " metres");
        if (limit < 1 || limit > 50) throw new IllegalArgumentException("limit must be between 1 and 50");
        int tag = category == null ? Query.ANY : World.CATEGORIES.indexOf(category);
        if (category != null && tag < 0) throw new IllegalArgumentException("category must be one of " + World.CATEGORIES);
        return new Query(new LatLng(lat, lng), radius, limit, tag);
    }

    private ResponseEntity<Result> answer(Query q, Function<Query, Answer> how, boolean count) {
        long t = System.nanoTime();
        Answer a = how.apply(q);
        checked.record(a.candidates());
        Details.Found known = details.of(a.hits().stream().map(Answer.Hit::point).toList());
        Map<Long, Place> found = known.places();
        // A place deleted a moment ago can still be in the index: without details it is left out.
        List<Found> list = a.hits().stream().filter(h -> found.containsKey(h.point().id())).map(h -> new Found(found.get(h.point().id()), Math.round(h.distance()))).toList();
        search.record(System.nanoTime() - t, TimeUnit.NANOSECONDS);
        // The address holds a position: a shared cache must not keep it.
        return ResponseEntity.ok().header("Cache-Control", "private, max-age=30").body(new Result(count ? a.matched() : null, !known.complete(), list));
    }

    @GetMapping("/places/{id}")
    Place get(@PathVariable long id) { return store.find(id).orElseThrow(() -> new ApiException(404, "place-not-found", "there is no place " + id)); }

    @PostMapping("/places")
    ResponseEntity<Place> create(@RequestHeader(value = "Authorization", required = false) String auth, @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody Place.Draft draft) {
        String owner = user(auth);
        if (key == null || !key.matches("[A-Za-z0-9_-]{8,64}")) throw new IllegalArgumentException("the header Idempotency-Key is required: 8 to 64 letters, digits, - or _");
        PlaceStore.Created c = store.create(owner, draft, key);
        Place p = c.place();
        if (c.repeated() && p.version() == 1 && !draft.describes(p))
            throw new ApiException(422, "key-reused", "this Idempotency-Key was used for a different place");
        return c.repeated() ? ResponseEntity.ok(p) : ResponseEntity.created(URI.create("/api/v1/places/" + p.id())).body(p);
    }

    @PutMapping("/places/{id}")
    Place update(@RequestHeader(value = "Authorization", required = false) String auth, @RequestHeader(value = "If-Match", required = false) String version, @PathVariable long id, @RequestBody Place.Draft draft) {
        String owner = user(auth);
        if (version == null || !version.matches("\"?[0-9]{1,9}\"?")) throw new ApiException(428, "version-required", "send the version you have seen in the header If-Match");
        int seen = Integer.parseInt(version.replace("\"", ""));
        return store.update(owner, id, seen, draft)
            .or(() -> store.find(id).filter(p -> p.version() == seen + 1 && draft.describes(p) && store.owner(id).filter(owner::equals).isPresent()))   // a retry of a change that arrived
            .orElseThrow(() -> refused(owner, id, "the place was changed since you read it; read it again"));
    }

    @DeleteMapping("/places/{id}")
    ResponseEntity<Void> delete(@RequestHeader(value = "Authorization", required = false) String auth, @PathVariable long id) {
        String owner = user(auth);
        if (!store.delete(owner, id)) throw refused(owner, id, "the place is being changed; try again");
        return ResponseEntity.noContent().build();
    }

    private ApiException refused(String owner, long id, String otherwise) {
        return store.owner(id).map(o -> o.equals(owner) ? new ApiException(412, "version-conflict", otherwise) : new ApiException(403, "not-your-place", "this place belongs to somebody else"))
            .orElseGet(() -> new ApiException(404, "place-not-found", "there is no place " + id));
    }

    private String user(String auth) {
        return tokens.verify(auth != null && auth.startsWith("Bearer ") ? auth.substring(7) : null).orElseThrow(() -> new ApiException(401, "not-signed-in", "a valid bearer token is required"));
    }

    @PostMapping("/dev/token")
    Map<String, String> token(@RequestBody TokenRequest r) {
        if (!props.devTokens()) throw new ApiException(404, "not-found", "not found");
        return Map.of("token", tokens.issue(r.user()));
    }

    @GetMapping("/index")
    Map<String, Object> index() { return Map.of("name", index.name(), "places", index.size(), "ageMillis", feed.age().toMillis()); }
}
