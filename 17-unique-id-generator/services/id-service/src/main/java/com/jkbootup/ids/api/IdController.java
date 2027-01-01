package com.jkbootup.ids.api;

import com.jkbootup.ids.Config.Codes;
import com.jkbootup.ids.IdProperties;
import com.jkbootup.ids.LabClock;
import com.jkbootup.ids.core.IdLayout;
import com.jkbootup.ids.core.PublicCode;
import com.jkbootup.ids.core.SnowflakeGenerator;
import com.jkbootup.ids.core.UuidV7Generator;
import com.jkbootup.ids.core.WorkerWindow;
import com.jkbootup.ids.lease.LeaseKeeper;
import com.jkbootup.ids.series.NumberSeries;
import com.jkbootup.ids.series.PostgresSeriesStore;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Identifiers travel as text: a JavaScript number is exact only up to 2^53, and these use 63 bits. */
@RestController
@RequestMapping("/v1")
class IdController {
    record Ids(String kind, List<String> ids) {}
    record Described(String id, String kind, Instant time, Integer worker, Integer sequence) {}
    record Boundary(Instant at, String lowestId) {}
    record CodeView(String id, String code) {}
    record SeriesRequest(Long startAt) {}
    record SeriesView(String tag, boolean created) {}
    record Node(Integer worker, Long epoch, Instant reservedFrom, Instant reservedUntil, Instant nodeTime, long clockOffsetMs,
                Map<String, NumberSeries.Stock> series) {}

    private final SnowflakeGenerator snowflake;
    private final UuidV7Generator uuids;
    private final NumberSeries series;
    private final PostgresSeriesStore seriesStore;
    private final LeaseKeeper keeper;
    private final Codes codes;
    private final IdProperties p;
    private final LabClock clock;
    private final Counter snowflakes, uuid7s, numbers;

    IdController(SnowflakeGenerator snowflake, UuidV7Generator uuids, NumberSeries series, PostgresSeriesStore seriesStore, LeaseKeeper keeper,
                 Codes codes, IdProperties p, LabClock clock, MeterRegistry meters) {
        this.snowflake = snowflake;
        this.uuids = uuids;
        this.series = series;
        this.seriesStore = seriesStore;
        this.keeper = keeper;
        this.codes = codes;
        this.p = p;
        this.clock = clock;
        this.snowflakes = meters.counter("ids.issued", "kind", "snowflake");
        this.uuid7s = meters.counter("ids.issued", "kind", "uuid7");
        this.numbers = meters.counter("ids.issued", "kind", "number");
    }

    @PostMapping("/ids/snowflake")
    Ids snowflake(@RequestParam(defaultValue = "1") int count) {
        SnowflakeGenerator.Batch b = snowflake.next(checked(count));
        List<String> ids = new ArrayList<>(count);
        for (int i = 0; i < count; i++) ids.add(Long.toString(b.id(i)));
        snowflakes.increment(count);
        return new Ids("snowflake", ids);
    }

    @PostMapping("/ids/uuid7")
    Ids uuid7(@RequestParam(defaultValue = "1") int count) {
        List<String> ids = new ArrayList<>(count);
        for (UUID id : uuids.next(checked(count))) ids.add(id.toString());
        uuid7s.increment(count);
        return new Ids("uuid7", ids);
    }

    @PostMapping("/series/{tag}/numbers")
    Ids numbers(@PathVariable String tag, @RequestParam(defaultValue = "1") int count) {
        List<String> ids = new ArrayList<>(count);
        for (long id : series.next(checkedTag(tag), checked(count))) ids.add(Long.toString(id));
        numbers.increment(count);
        return new Ids("number", ids);
    }

    @PutMapping("/series/{tag}")
    ResponseEntity<SeriesView> createSeries(@PathVariable String tag, @RequestBody SeriesRequest body,
                                            @RequestHeader(name = "X-Operator-Key", required = false) String key) {
        operator(key);
        long start = body.startAt() == null ? 1 : body.startAt();
        if (start < 1 || start > 1L << 62) throw new IllegalArgumentException("startAt must be 1 to 2^62");
        boolean created = seriesStore.create(checkedTag(tag), start);
        return ResponseEntity.status(created ? HttpStatus.CREATED : HttpStatus.OK).body(new SeriesView(tag, created));
    }

    @GetMapping("/ids/{id}")
    Described describe(@PathVariable String id) {
        if (id.length() == 36) {
            UUID u = UUID.fromString(id);
            return new Described(id, "uuid7", Instant.ofEpochMilli(UuidV7Generator.millisOf(u)), null, null);
        }
        IdLayout.Parts x = IdLayout.parse(number(id));
        return new Described(id, "snowflake", x.time(), x.worker(), x.sequence());
    }

    @GetMapping("/boundaries")
    Boundary boundary(@RequestParam Instant at) {
        return new Boundary(at, Long.toString(IdLayout.lowestAt(at)));
    }

    @GetMapping("/ids/{id}/public-code")
    CodeView encode(@PathVariable String id) {
        long value = number(id);
        if (value < 0) throw new IllegalArgumentException("an identifier is never negative");
        return new CodeView(id, code().encode(value));
    }

    /** Only for operators: an open decoder would give everyone what the code hides. Services keep the key and decode for themselves. */
    @GetMapping("/public-codes/{code}")
    CodeView decode(@PathVariable String code, @RequestHeader(name = "X-Operator-Key", required = false) String key) {
        operator(key);
        long id = code().decode(code);
        if (id < 0) throw new IllegalArgumentException("not a code of this service");
        return new CodeView(Long.toString(id), code);
    }

    @GetMapping("/node")
    Node node() {
        WorkerWindow w = snowflake.window();
        return new Node(w == null ? null : w.worker(), w == null ? null : w.epoch(), w == null ? null : Instant.ofEpochMilli(w.from()),
                w == null ? null : Instant.ofEpochMilli(w.until()), Instant.ofEpochMilli(clock.millis()), keeper.clockOffsetMs(), series.stock());
    }

    @PostMapping("/lab/clock")
    Map<String, Long> moveClock(@RequestParam long offsetMs) {
        if (!p.lab()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        clock.offset(offsetMs);
        return Map.of("offsetMs", offsetMs);
    }

    private int checked(int count) {
        if (count < 1 || count > p.maxBatch()) throw new IllegalArgumentException("count must be 1 to " + p.maxBatch());
        return count;
    }

    private static String checkedTag(String tag) {
        if (!tag.matches("[a-z][a-z0-9-]{0,39}")) throw new IllegalArgumentException("a series name has 1 to 40 of a-z, 0-9 and -, and starts with a letter");
        return tag;
    }

    private static long number(String id) {
        try {
            return Long.parseLong(id);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("neither a 64-bit number nor a UUID");
        }
    }

    private PublicCode code() {
        return codes.code().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "public codes are not configured"));
    }

    private void operator(String key) {
        String expected = p.operatorKey();
        boolean ok = expected != null && !expected.isBlank() && key != null
                && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), key.getBytes(StandardCharsets.UTF_8));
        if (!ok) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "this needs the operator key");
    }
}
