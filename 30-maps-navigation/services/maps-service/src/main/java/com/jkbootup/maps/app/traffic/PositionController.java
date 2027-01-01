package com.jkbootup.maps.app.traffic;

import com.jkbootup.maps.app.shared.ApiException;
import com.jkbootup.maps.app.shared.MapWorld;
import com.jkbootup.maps.app.shared.Wire;
import com.jkbootup.maps.core.city.Projection;
import com.jkbootup.maps.core.match.HmmMatcher;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.nio.ByteBuffer;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Takes positions in. It answers when the log has them: from then on a crash of any node loses nothing. */
@RestController
@ConditionalOnProperty(name = "maps.role", havingValue = "traffic")
class PositionController {
    record Position(@DecimalMin("-90") @DecimalMax("90") double lat, @DecimalMin("-180") @DecimalMax("180") double lon, @Positive long atMillis) {}
    record Report(@NotBlank @Size(min = 8, max = 64) String vehicleId, @NotEmpty @Size(max = 120) List<@Valid @NotNull Position> positions) {}
    record Reports(@NotEmpty @Size(max = 500) List<@Valid @NotNull Report> reports) {}
    record Accepted(int positions) {}

    private final Producer<byte[], byte[]> producer;
    private final Projection projection;
    private final Pseudonyms pseudonyms;
    private final Clock clock;
    private final Counter accepted, refused;

    PositionController(Producer<byte[], byte[]> producer, MapWorld world, Pseudonyms pseudonyms, Clock clock, MeterRegistry meters) {
        this.producer = producer;
        this.projection = world.graph().projection;
        this.pseudonyms = pseudonyms;
        this.clock = clock;
        this.accepted = meters.counter("maps.positions", "result", "accepted");
        this.refused = meters.counter("maps.positions", "result", "wrong-time");
    }

    @PostMapping("/api/v1/positions")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Accepted accept(@Valid @RequestBody Reports body) {
        long now = clock.millis();
        List<Future<RecordMetadata>> sent = new ArrayList<>();
        int count = 0;
        for (Report r : body.reports) {
            List<HmmMatcher.Point> points = new ArrayList<>(r.positions.size());
            for (Position p : r.positions) {
                // A clock that runs ahead would push the window forward and make everybody else's reports look old.
                if (p.atMillis > now + 10_000 || p.atMillis < now - 600_000) { refused.increment(); continue; }
                points.add(new HmmMatcher.Point(projection.x(p.lon), projection.y(p.lat), p.atMillis));
            }
            if (points.isEmpty()) continue;
            long vehicle = pseudonyms.of(r.vehicleId, points.getFirst().atMillis());
            // The vehicle is the key: its positions stay in order, and one matcher sees them all.
            sent.add(producer.send(new ProducerRecord<>(Wire.POSITIONS, ByteBuffer.allocate(8).putLong(vehicle).array(), Wire.positions(new Wire.Positions(vehicle, points)))));
            count += points.size();
        }
        try {
            for (Future<RecordMetadata> f : sent) f.get(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (Exception e) {
            throw unavailable();
        }
        accepted.increment(count);
        return new Accepted(count);
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "log-unavailable", "Positions cannot be stored now. Keep the newest ones and send them later; repeats are recognised.");
    }
}
