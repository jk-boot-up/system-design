package com.jkbootup.ids.series;

import com.jkbootup.ids.IdProperties;
import com.jkbootup.ids.core.IdClock;
import com.jkbootup.ids.core.RangeSource;
import com.jkbootup.ids.core.SegmentAllocator;
import com.jkbootup.ids.core.SegmentAllocator.UnknownTagException;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One allocator for each series this node has been asked for. */
public class NumberSeries implements AutoCloseable {
    private static final long WAIT_MS = 2000;

    public record Stock(long remaining, long step) {}

    private final RangeSource source;
    private final IdClock clock;
    private final IdProperties p;
    private final MeterRegistry meters;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<String, SegmentAllocator> allocators = new ConcurrentHashMap<>();
    private final Set<String> measured = ConcurrentHashMap.newKeySet();

    public NumberSeries(RangeSource source, IdClock clock, IdProperties p, MeterRegistry meters) {
        this.source = source;
        this.clock = clock;
        this.p = p;
        this.meters = meters;
    }

    public long[] next(String tag, int count) {
        SegmentAllocator a = allocators.computeIfAbsent(tag, t ->
                new SegmentAllocator(t, source, executor, clock, p.rangeMin(), p.rangeMax(), p.rangeTarget().toMillis(), WAIT_MS));
        try {
            long[] ids = a.next(count);
            // Registered only after a success, so asking for series that do not exist cannot fill the memory with gauges.
            if (measured.add(tag)) Gauge.builder("ids.series.remaining", a, SegmentAllocator::remaining).tag("series", tag).register(meters);
            return ids;
        } catch (UnknownTagException e) {
            allocators.remove(tag, a);
            throw e;
        }
    }

    public Map<String, Stock> stock() {
        Map<String, Stock> out = new TreeMap<>();
        allocators.forEach((tag, a) -> out.put(tag, new Stock(a.remaining(), a.step())));
        return out;
    }

    @Override
    public void close() {
        executor.close();
    }
}
