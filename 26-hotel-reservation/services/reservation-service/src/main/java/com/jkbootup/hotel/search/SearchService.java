package com.jkbootup.hotel.search;

import com.jkbootup.hotel.core.Pricing;
import com.jkbootup.hotel.core.RatePlan;
import com.jkbootup.hotel.core.Stay;
import com.jkbootup.hotel.search.AvailabilityCache.Key;
import com.jkbootup.hotel.search.AvailabilityCache.Value;
import com.jkbootup.hotel.store.Catalogue;
import com.jkbootup.hotel.store.Catalogue.Offer;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** Which hotels of a city have rooms for the whole stay, cheapest first. The answer is a hint: only the booking decides. */
@Service
public class SearchService {
    public record Found(long hotelId, String hotel, long roomTypeId, String roomType, int sleeps, int roomsLeft, String currency, Map<RatePlan, Long> totalCents) {}

    public record Results(List<Found> results, int nightsFromCache, int nightsAsked) {}

    private final Catalogue catalogue;
    private final AvailabilityCache cache;
    private final Clock clock;
    private final MeterRegistry metrics;

    SearchService(Catalogue catalogue, AvailabilityCache cache, Clock clock, MeterRegistry metrics) { this.catalogue = catalogue; this.cache = cache; this.clock = clock; this.metrics = metrics; }

    public Results search(String city, Stay stay, int guests, int rooms) { return metrics.timer("hotel.search").record(() -> find(city, stay, guests, rooms)); }

    private Results find(String city, Stay stay, int guests, int rooms) {
        List<Offer> offers = catalogue.inCity(city).stream()
                .filter(o -> o.roomType().sleeps() * rooms >= guests && !stay.checkIn().isBefore(o.hotel().time().businessDate(clock.instant()))).toList();
        if (offers.isEmpty()) return new Results(List.of(), 0, 0);
        List<LocalDate> nights = stay.nights();
        AvailabilityCache.Answer a = cache.get(offers.stream().map(o -> o.roomType().id()).toList(), nights);
        List<Found> found = new ArrayList<>();
        for (Offer o : offers) {
            List<Value> v = nights.stream().map(n -> a.values().get(new Key(o.roomType().id(), n))).toList();
            int left = v.stream().mapToInt(Value::left).min().orElse(0);       // a stay is as available as its fullest night
            if (left < rooms) continue;
            Map<RatePlan, Long> price = new LinkedHashMap<>();
            for (RatePlan p : RatePlan.values()) price.put(p, Pricing.quote(v.stream().map(Value::priceCents).toList(), p, rooms).totalCents());
            found.add(new Found(o.hotel().id(), o.hotel().name(), o.roomType().id(), o.roomType().name(), o.roomType().sleeps(), left, o.hotel().currency(), price));
        }
        found.sort(Comparator.comparing((Found f) -> f.totalCents.get(RatePlan.SAVER)).thenComparing(Found::roomTypeId));
        int asked = offers.size() * nights.size();
        metrics.counter("hotel.search.nights", "source", "cache").increment(a.fromCache());
        metrics.counter("hotel.search.nights", "source", "database").increment(asked - a.fromCache());
        return new Results(found.stream().limit(50).toList(), a.fromCache(), asked);
    }
}
