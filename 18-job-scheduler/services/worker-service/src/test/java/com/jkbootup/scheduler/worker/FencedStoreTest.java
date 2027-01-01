package com.jkbootup.scheduler.worker;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.scheduler.worker.FencedStore.Answer;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class FencedStoreTest {
    private final FencedStore s = new FencedStore();

    @Test
    void aWokenWorkerCannotOverwriteItsSuccessor() {
        assertThat(s.put("report", "new", "run/main", 8L)).isEqualTo(Answer.WRITTEN);
        assertThat(s.put("report", "old", "run/main", 7L)).isEqualTo(Answer.STALE_TOKEN);
        assertThat(s.get("report").value()).isEqualTo("new");
    }

    @Test
    void withoutATokenTheOldValueWins() {
        s.put("report", "new", "run/main", null);
        s.put("report", "old", "run/main", null);
        assertThat(s.get("report")).isEqualTo(new FencedStore.Entry("old", 0, 2, 0, 0));
    }

    @Test
    void theSameWorkCountsOnce() {
        s.put("report", "v", "run-a/main", 7L);
        assertThat(s.put("report", "v", "run-a/main", 9L)).isEqualTo(Answer.ALREADY_DONE);
        assertThat(s.put("report", "v", "run-a/main", 8L)).as("9 has been here").isEqualTo(Answer.STALE_TOKEN);
        assertThat(s.put("report", "w", "run-b/main", 10L)).isEqualTo(Answer.WRITTEN);
        assertThat(s.get("report")).isEqualTo(new FencedStore.Entry("w", 10, 2, 1, 1));
    }

    @Test
    void theRecordHandlerSendsItsTokenOverHttp() throws Exception {
        try (TargetServer target = new TargetServer(0)) {
            Handler h = Handlers.all("w1", "http://localhost:" + target.port()).get("record");
            var payload = JsonMapper.builder().build().readTree("{\"resource\":\"r\",\"value\":\"v\"}");
            UUID run = UUID.randomUUID();
            for (long token : List.of(5L, 6L)) h.run(new Task(run, run, "j", "main", "record", payload, 1, 3, token, 1_000, ""));
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> h.run(new Task(run, run, "j", "main", "record", payload, 1, 3, 4L, 1_000, "")))
                    .isInstanceOf(Handler.Permanent.class).hasMessageContaining("refused token 4");
        }
    }
}
