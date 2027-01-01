package com.jkbootup.judge.runner.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
class AcceptLoopTest {
    final List<Long> pauses = new ArrayList<>();

    @Test void aDoorThatNeverOpensEndsTheSupervisorInsteadOfSpinning() {
        AtomicInteger tries = new AtomicInteger();
        var loop = new AcceptLoop<String>(() -> { tries.incrementAndGet(); throw new IOException("Operation not permitted"); }, g -> { }, pauses::add, m -> { });
        assertThatThrownBy(loop::run).isInstanceOf(AcceptLoop.Deaf.class).hasRootCauseMessage("Operation not permitted");
        assertThat(tries).hasValue(AcceptLoop.PATIENCE);
        assertThat(pauses).containsExactly(100L, 200L, 400L, 800L, 1600L);
    }

    @Test void oneFailureIsForgottenAfterTheNextGuest() {
        AtomicInteger n = new AtomicInteger();
        List<String> served = new ArrayList<>();
        var loop = new AcceptLoop<String>(() -> {
            int i = n.incrementAndGet();
            if (i > 20 || i % 2 == 1) throw new IOException("now and then");
            return "guest" + i;
        }, served::add, pauses::add, m -> { });
        assertThatThrownBy(loop::run).isInstanceOf(AcceptLoop.Deaf.class);
        assertThat(served).hasSize(10);
    }

    /** Java calls "accept" on a socket file, and other libraries "accept4": both are needed. The rest of this list must stay out. */
    @Test void theFilterKnowsWhatTheSupervisorNeedsAndNothingDangerous() throws IOException {
        String profile = Files.readString(Path.of(System.getProperty("seccomp.profile")));
        assertThat(profile).contains("\"defaultAction\": \"SCMP_ACT_ERRNO\"").contains("\"accept\"", "\"accept4\"", "\"bind\"", "\"listen\"", "\"connect\"");
        for (String refused : List.of("ptrace", "bpf", "mount", "umount2", "unshare", "setns", "pivot_root", "chroot", "io_uring_setup", "keyctl", "add_key", "userfaultfd", "memfd_create",
                "process_vm_readv", "process_vm_writev", "perf_event_open", "init_module", "finit_module", "kexec_load", "shmget", "msgget", "semget", "mq_open", "open_by_handle_at")) {
            assertThat(profile).doesNotContain("\"" + refused + "\"");
        }
    }
}
