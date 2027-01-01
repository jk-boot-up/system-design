package com.jkbootup.judge.runner.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * The same C library function becomes another system call on another processor: ARM has only "fchownat" where Intel and AMD machines still use "chown".
 * A filter written and tried on one of them can stop everything on the other, so both names of each pair must be allowed.
 */
class SeccompProfileTest {
    private static final Map<String, Set<String>> OLDER_NAMES = Map.ofEntries(
            Map.entry("fchownat", Set.of("chown", "lchown")), Map.entry("fchmodat", Set.of("chmod")), Map.entry("faccessat", Set.of("access")),
            Map.entry("openat", Set.of("open", "creat")), Map.entry("newfstatat", Set.of("stat", "lstat")), Map.entry("unlinkat", Set.of("unlink", "rmdir")),
            Map.entry("mkdirat", Set.of("mkdir")), Map.entry("renameat", Set.of("rename")), Map.entry("linkat", Set.of("link")),
            Map.entry("symlinkat", Set.of("symlink")), Map.entry("readlinkat", Set.of("readlink")), Map.entry("utimensat", Set.of("utime", "utimes")),
            Map.entry("pipe2", Set.of("pipe")), Map.entry("dup3", Set.of("dup2")), Map.entry("ppoll", Set.of("poll")), Map.entry("pselect6", Set.of("select")),
            Map.entry("epoll_pwait", Set.of("epoll_wait")), Map.entry("epoll_create1", Set.of("epoll_create")), Map.entry("eventfd2", Set.of("eventfd")),
            Map.entry("getdents64", Set.of("getdents")), Map.entry("setitimer", Set.of("alarm")), Map.entry("prctl", Set.of("arch_prctl")));

    private final Set<String> named = Pattern.compile("\"([a-z0-9_]+)\"").matcher(read()).results().map(m -> m.group(1)).collect(Collectors.toSet());

    private static String read() {
        try {
            return Files.readString(Path.of(System.getProperty("seccomp.profile")));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test void whatOneProcessorMayDoTheOtherMayDoAsWell() {
        OLDER_NAMES.forEach((modern, older) -> {
            assertThat(named).contains(modern);
            assertThat(named).as("older names of " + modern).containsAll(older);
        });
    }

    @Test void theDangerousCallsAreNotNamed() {
        assertThat(named).doesNotContain("ptrace", "bpf", "mount", "unshare", "setns", "io_uring_setup", "keyctl", "userfaultfd", "memfd_create",
                "shmget", "msgget", "semget", "mq_open", "mknod", "mknodat", "chroot", "pivot_root", "process_vm_writev", "perf_event_open");
    }
}
