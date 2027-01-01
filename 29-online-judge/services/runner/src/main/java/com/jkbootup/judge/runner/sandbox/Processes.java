package com.jkbootup.judge.runner.sandbox;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * Everything that runs as the submission's user, seen through /proc. The user id is the net: a child, a grandchild or a process that moved to its
 * own session still carries it, so counting and killing by user leaves nothing behind.
 */
final class Processes {
    record Usage(int count, long cpuMillis, long residentKb, long largestKb) { }

    private static final int TICKS_PER_SECOND = 100;           // fixed for user space on Linux
    private static final Path PROC = Path.of("/proc");
    private final int uid;

    Processes(int uid) { this.uid = uid; }

    Usage usage() {
        int count = 0;
        long ticks = 0, residentKb = 0, largestKb = 0;
        try (DirectoryStream<Path> pids = Files.newDirectoryStream(PROC, "[0-9]*")) {
            for (Path pid : pids) {
                try {
                    Status s = Status.parse(Files.readString(pid.resolve("status")));
                    if (s.uid() != uid || s.zombie()) continue;
                    count += s.threads();                       // the limit on processes counts threads as well
                    residentKb += s.residentKb();
                    largestKb = Math.max(largestKb, s.residentKb());
                    ticks += ticks(Files.readString(pid.resolve("stat")));
                } catch (IOException gone) {
                    // It ended between listing and reading.
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot read /proc", e);
        }
        return new Usage(count, ticks * 1000 / TICKS_PER_SECOND, residentKb, largestKb);
    }

    /**
     * The memory of one submission. Adding up its processes counts a page once for each process that shares it, and after a fork they share nearly everything: fourteen small children looked
     * like 95 MB. The container knows better, because it counts every page once; but its number also holds what the supervisor took meanwhile. So the smaller of both counts, and never less than
     * the largest process alone.
     */
    static long memoryKb(Usage u, long containerBeforeKb, long containerNowKb) {
        if (containerBeforeKb < 0 || containerNowKb < 0) return u.residentKb();
        return Math.min(u.residentKb(), Math.max(u.largestKb(), containerNowKb - containerBeforeKb));
    }

    record Status(int uid, boolean zombie, int threads, long residentKb) {
        static Status parse(String text) {
            int uid = -1, threads = 0;
            long rss = 0;
            boolean zombie = false;
            for (String line : text.split("\n")) {
                if (line.startsWith("State:")) zombie = line.contains("Z") || line.contains("X");
                else if (line.startsWith("Uid:")) uid = Integer.parseInt(line.split("\\s+")[1]);
                else if (line.startsWith("VmRSS:")) rss = Long.parseLong(line.split("\\s+")[1]);
                else if (line.startsWith("Threads:")) threads = Integer.parseInt(line.split("\\s+")[1]);
            }
            return new Status(uid, zombie, threads, rss);
        }
    }

    /** User and system time of the process and of the children it waited for. The program chooses its own name, so parsing starts after the last ")". */
    static long ticks(String stat) {
        String[] f = stat.substring(stat.lastIndexOf(')') + 2).split(" ");
        return Long.parseLong(f[11]) + Long.parseLong(f[12]) + Long.parseLong(f[13]) + Long.parseLong(f[14]);
    }

    /**
     * Kills all of them at once. A loop over process ids would race with a program that keeps starting new ones; "signal everybody I may signal",
     * sent by a process of the same user, is one step inside the kernel. Returns false if something survived, and then the sandbox must not be used again.
     */
    boolean killAll() throws IOException, InterruptedException {
        for (int attempt = 0; attempt < 50; attempt++) {
            if (usage().count() == 0) return true;
            asSubmission("kill -9 -1");
            Thread.sleep(attempt < 5 ? 2 : 20);
        }
        return usage().count() == 0;
    }

    void asSubmission(String script) throws IOException, InterruptedException {
        String id = Integer.toString(uid);
        Process p = new ProcessBuilder("setpriv", "--reuid", id, "--regid", id, "--clear-groups", "/bin/bash", "-c", script)
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroyForcibly();
    }
}
