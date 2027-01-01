package com.jkbootup.scheduler;

import com.jkbootup.scheduler.node.ReadySignal;
import com.jkbootup.scheduler.node.SchedulerNode;
import com.jkbootup.scheduler.store.DbClock;
import com.jkbootup.scheduler.store.FireStore;
import com.jkbootup.scheduler.store.ShardStore;
import com.jkbootup.scheduler.store.TaskStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration
class Config {
    /** The clock error is a switch for demonstrations: a node with a clock that is minutes wrong must behave like any other. */
    @Bean DbClock dbClock(JdbcClient db, SchedulerProperties p) {
        DbClock c = new DbClock(db, Clock.offset(Clock.systemUTC(), p.wallClockError()));
        c.sync();
        return c;
    }

    @Bean RandomGenerator random() { return () -> ThreadLocalRandom.current().nextLong(); }       // no state shared between threads

    @Bean ReadySignal readySignal() { return new ReadySignal(); }

    @Bean(initMethod = "start", destroyMethod = "close")
    @ConditionalOnBooleanProperty(name = "scheduler.node-enabled", matchIfMissing = true)
    SchedulerNode schedulerNode(SchedulerProperties p, DataSource source, DbClock clock, ShardStore shards, FireStore fire, TaskStore tasks, ReadySignal ready, MeterRegistry meters) {
        return new SchedulerNode(p, source, clock, shards, fire, tasks, ready, meters);
    }

    /** Waiting claims would otherwise hold up a graceful stop for as long as they are willing to wait. */
    @Bean ApplicationListener<ContextClosedEvent> releaseWaitingClaims(ReadySignal ready) { return e -> ready.close(); }

    @Bean HealthIndicator triggerThread(ObjectProvider<SchedulerNode> node) {
        return () -> {
            SchedulerNode n = node.getIfAvailable();
            return n == null || n.turning() ? Health.up().build() : Health.down().withDetail("reason", "the trigger thread does not turn").build();
        };
    }
}
