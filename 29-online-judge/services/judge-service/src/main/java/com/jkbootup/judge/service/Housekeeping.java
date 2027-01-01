package com.jkbootup.judge.service;

import com.jkbootup.judge.JudgeProperties;
import com.jkbootup.judge.core.RunnerPlan;
import com.jkbootup.judge.store.QueueStore;
import com.jkbootup.judge.store.Rows.QueueState;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.function.ToDoubleFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Takes work away from silent runners, and measures the queue for the dashboards and for the autoscaler. */
@Component
public class Housekeeping {
    private static final Logger log = LoggerFactory.getLogger(Housekeeping.class);
    private final JudgeService judge;
    private final QueueStore queue;
    private final RunnerPlan plan;
    private final Clock clock;
    private volatile QueueState seen = new QueueState(0, 0, 0, 1, 0);

    public Housekeeping(JudgeService judge, QueueStore queue, JudgeProperties p, Clock clock, MeterRegistry metrics) {
        this.judge = judge;
        this.queue = queue;
        this.clock = clock;
        this.plan = new RunnerPlan(p.minRunners(), p.maxRunners(), p.targetQueueSeconds());
        gauge(metrics, "judge.queue.tasks", h -> h.seen.queued());
        gauge(metrics, "judge.queue.running", h -> h.seen.running());
        gauge(metrics, "judge.queue.oldest.seconds", h -> h.seen.oldestSeconds());
        gauge(metrics, "judge.task.seconds", h -> h.seen.secondsPerTask());
        gauge(metrics, "judge.runners.desired", h -> h.desired(h.seen));
    }

    private void gauge(MeterRegistry m, String name, ToDoubleFunction<Housekeeping> f) { m.gauge(name, this, f); }

    @Scheduled(fixedDelayString = "${judge.sweep-interval}")
    void tick() {
        try {
            judge.sweep();
            seen = queue.state(clock.instant());
        } catch (RuntimeException e) {
            log.warn("housekeeping skipped: {}", e.getMessage());
        }
    }

    public QueueState now() { return queue.state(clock.instant()); }
    public int desired(QueueState s) { return plan.desired(s.queued(), s.running(), s.secondsPerTask(), (int) Math.max(s.runners(), 1)); }
}
