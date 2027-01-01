package com.jkbootup.scheduler.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.scheduler.api.Dtos.JobRequest;
import com.jkbootup.scheduler.api.Dtos.TaskRequest;
import com.jkbootup.scheduler.core.MisfirePolicy;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class JobRulesTest {
    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    private static TaskRequest task(String key, String... deps) { return new TaskRequest(key, "noop", null, List.of(deps), null, null, null, null); }
    private static JobRequest job(String cron, String zone, Instant at, MisfirePolicy p, Boolean overlap, TaskRequest... t) {
        return new JobRequest(cron, zone, at, p, null, null, overlap, null, null, List.of(t));
    }

    @Test
    void fillsInDefaults() {
        var s = JobRules.check("nightly", job("0 2 * * *", "Europe/Berlin", null, null, null, task(null)), NOW);
        assertThat(s.misfirePolicy()).isEqualTo(MisfirePolicy.FIRE_ONCE);
        assertThat(s.tasks().getFirst().key()).isEqualTo("main");
        assertThat(s.tasks().getFirst().maxAttempts()).isEqualTo(3);
    }

    @Test
    void saysWhatIsWrong() {
        refused("not both", "x", job("* * * * *", null, NOW, null, null, task("a")));
        refused("never fires", "x", job("0 0 30 2 *", null, null, null, null, task("a")));
        refused("unknown time zone", "x", job("0 0 * * *", "Mars/Base", null, null, null, task("a")));
        refused("needs allowOverlap", "x", job("0 0 * * *", null, null, MisfirePolicy.FIRE_ALL, false, task("a")));
        refused("cycle", "x", job(null, null, null, null, null, task("a", "b"), task("b", "a")));
        refused("two tasks", "x", job(null, null, null, null, null, task("a"), task("a")));
        refused("1 to 50 tasks", "x", job(null, null, null, null, null));
        refused("job name", "../etc", job(null, null, null, null, null, task("a")));
    }

    private static void refused(String text, String name, JobRequest r) {
        assertThatThrownBy(() -> JobRules.check(name, r, NOW)).isInstanceOf(ApiProblem.class).satisfies(e -> assertThat(((ApiProblem) e).getBody().getDetail()).contains(text));
    }
}
