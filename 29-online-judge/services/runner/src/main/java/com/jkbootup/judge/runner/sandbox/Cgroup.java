package com.jkbootup.judge.runner.sandbox;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** The limits of this container as the kernel sees them. */
final class Cgroup {
    private static final Path ROOT = Path.of("/sys/fs/cgroup");

    private Cgroup() { }

    /** How often the kernel had to kill something in this container because its memory was used up. */
    static long oomKills() {
        try {
            for (String line : Files.readAllLines(ROOT.resolve("memory.events"))) {
                if (line.startsWith("oom_kill ")) return Long.parseLong(line.substring(9).trim());
            }
        } catch (IOException e) {
            // Not available on this machine; the watch on resident memory still works.
        }
        return 0;
    }

    /** Memory of all processes in this container that no file stands behind; shared pages count once. -1 where the kernel does not tell. */
    static long anonymousKb() {
        try {
            for (String line : Files.readAllLines(ROOT.resolve("memory.stat"))) {
                if (line.startsWith("anon ")) return Long.parseLong(line.substring(5).trim()) / 1024;
            }
        } catch (IOException e) {
            // The caller then falls back to adding up the processes, which is never too little.
        }
        return -1;
    }

    static String limit(String file) {
        try {
            return Files.readString(ROOT.resolve(file)).trim();
        } catch (IOException e) {
            return "max";
        }
    }
}
