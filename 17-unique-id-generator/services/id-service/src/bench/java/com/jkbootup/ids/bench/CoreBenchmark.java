package com.jkbootup.ids.bench;

import com.jkbootup.ids.core.PublicCode;
import com.jkbootup.ids.core.SnowflakeGenerator;
import com.jkbootup.ids.core.UuidV7Generator;
import com.jkbootup.ids.core.WorkerWindow;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.annotations.Warmup;

/**
 * What the algorithm costs without a network. The clock runs a thousand times faster than time, so the limit of 4096 identifiers a millisecond, which is
 * part of the layout and not of the code, does not hide the cost.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(value = 1, jvmArgs = {"-Xmx256m"})
public class CoreBenchmark {
    static final long START_NS = System.nanoTime(), START_MS = System.currentTimeMillis();

    final SnowflakeGenerator snowflake = new SnowflakeGenerator(() -> START_MS + (System.nanoTime() - START_NS) / 1000, 50, 1000);
    final SnowflakeGenerator realClock = new SnowflakeGenerator(System::currentTimeMillis, 50, 1000);
    final UuidV7Generator uuid7 = new UuidV7Generator(System::currentTimeMillis, new SecureRandom());
    final PublicCode code = new PublicCode(Map.of('A', "a secret of the benchmark, 32 bytes".getBytes(StandardCharsets.UTF_8)));
    final AtomicLong counter = new AtomicLong();

    public CoreBenchmark() {
        snowflake.open(new WorkerWindow(1, 1, 0, Long.MAX_VALUE - 1, -1));
        realClock.open(new WorkerWindow(1, 1, 0, Long.MAX_VALUE - 1, -1));
    }

    @Benchmark
    @Threads(1)
    public long snowflakeOneThread() {
        return snowflake.next();
    }

    @Benchmark
    @Threads(4)
    public long snowflakeFourThreads() {
        return snowflake.next();
    }

    @Benchmark
    @Threads(1)
    public long snowflakeRealClockLimitedByLayout() {
        return realClock.next();
    }

    @Benchmark
    @Threads(1)
    public UUID uuid7One() {
        return uuid7.next();
    }

    @Benchmark
    @Threads(1)
    public UUID[] uuid7BatchOf100() {
        return uuid7.next(100);
    }

    @Benchmark
    @Threads(1)
    public UUID uuid4OfTheJdk() {
        return UUID.randomUUID();
    }

    @Benchmark
    @Threads(1)
    public String publicCode() {
        return code.encode(counter.incrementAndGet());
    }
}
