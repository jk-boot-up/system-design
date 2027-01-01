package com.jkbootup.judge.runner.sandbox;

import com.jkbootup.judge.runner.core.Language;
import com.jkbootup.judge.runner.core.Limits;
import com.jkbootup.judge.runner.core.Outcome;
import com.jkbootup.judge.runner.core.Stop;
import com.jkbootup.judge.runner.wire.Wire.Compiled;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runs one program at a time under a user that owns nothing. The kernel enforces the hard limits; this class watches them more finely (every 15 ms),
 * so that it can say which one was reached.
 *
 * <pre>
 * /box/ctl   0700 root               reports of the launcher; the program cannot even list it
 * /box/app   0750 root:submission    the program: readable, not writable
 * /box/out   0770 root:submission    exists only while compiling; the only place a submission can ever write to
 * </pre>
 */
final class Cage {
    private static final int WATCH_MILLIS = 15, STDERR_BYTES = 4096, MAX_CLASS_BYTES = 4 * 1024 * 1024, MAX_CLASSES = 200;
    static final Limits COMPILE_LIMITS = new Limits(8_000, 20_000, 200, 64 * 1024, 64);

    private final Path box, ctl, app, out, launcher;
    private final int uid;
    private final Processes processes;
    private Language language;

    Cage(Path box, Path launcher, int uid) throws IOException, InterruptedException {
        this.box = box;
        this.launcher = launcher;
        this.uid = uid;
        this.processes = new Processes(uid);
        ctl = box.resolve("ctl");
        app = box.resolve("app");
        out = box.resolve("out");
        folder(ctl, "rwx------", false);
        reset();
    }

    /** Back to an empty cage. Throws when that is impossible; the supervisor then ends and the container starts fresh. */
    void reset() throws IOException, InterruptedException {
        if (!processes.killAll()) throw new CageBroken("a process of the submission survived");
        language = null;
        if (Files.exists(out, LinkOption.NOFOLLOW_LINKS)) {
            processes.asSubmission("rm -rf " + out + "/* " + out + "/.[!.]*");      // folders it made can only be emptied by its own user
            empty(out);
            Files.delete(out);
        }
        if (Files.exists(app)) empty(app);
        folder(app, "rwxr-x---", true);
    }

    Compiled compile(Language lang, byte[] source) throws IOException, InterruptedException {
        reset();
        write(app.resolve(lang.sourceFile()), source);
        folder(out, "rwxrwx---", true);
        Outcome run = execute(lang.compile(out.toString()), COMPILE_LIMITS, COMPILE_LIMITS.memoryMb() + 60, Language.UNLIMITED, new byte[0]);
        String message = (run.stderr() + new String(run.output(), StandardCharsets.UTF_8)).strip();
        if (run.stop() != Stop.NONE) message = "The compiler was stopped: " + run.stop().name().toLowerCase() + " limit.";
        boolean ok = run.stop() == Stop.NONE && run.exitCode() == 0;
        Map<String, byte[]> files = !ok ? Map.of() : lang == Language.JAVA ? collectClasses() : Map.of(lang.sourceFile(), source);
        if (ok && lang == Language.JAVA && !files.containsKey("Main.class")) {
            ok = false;
            files = Map.of();
            message = "The program needs a class named Main, outside any package.";
        }
        reset();
        return new Compiled(ok, ok ? "" : message.isEmpty() ? "The compiler ended with code " + run.exitCode() : message, run.cpuMillis(), files);
    }

    void load(Language lang, Map<String, byte[]> files) throws IOException, InterruptedException {
        reset();
        for (var f : files.entrySet()) write(app.resolve(f.getKey()), f.getValue());
        language = lang;
    }

    Outcome run(Limits limits, byte[] input) throws IOException, InterruptedException {
        if (language == null) throw new IOException("run before load");
        return execute(language.run(limits.memoryMb()), limits, language.residentLimitMb(limits.memoryMb()),
                language.addressSpaceKb(limits.memoryMb()), input);
    }

    private Outcome execute(List<String> command, Limits limits, int residentMb, long addressSpaceKb, byte[] input) throws IOException, InterruptedException {
        Path report = ctl.resolve("report");
        Files.deleteIfExists(report);
        List<String> line = new ArrayList<>(List.of(launcher.toString(), Integer.toString(uid), report.toString(), Long.toString(limits.cpuSecondsCeiling()),
                Integer.toString(limits.processes()), addressSpaceKb == Language.UNLIMITED ? "unlimited" : Long.toString(addressSpaceKb), app.toString()));
        line.addAll(command);
        long oomKillsBefore = Cgroup.oomKills(), memoryBefore = Cgroup.anonymousKb();
        long started = System.nanoTime();
        Process process = new ProcessBuilder(line).start();
        Thread feeder = Thread.ofVirtual().start(() -> feed(process.getOutputStream(), input));
        Collector stdout = new Collector(process.getInputStream(), limits.outputBytes()), stderr = new Collector(process.getErrorStream(), STDERR_BYTES);

        Stop stop = Stop.NONE;
        long peakKb = 0, watchedCpu = 0;
        int peakCount = 0;
        while (!process.waitFor(WATCH_MILLIS, TimeUnit.MILLISECONDS)) {
            Processes.Usage u = processes.usage();
            long usedKb = Processes.memoryKb(u, memoryBefore, Cgroup.anonymousKb());
            peakKb = Math.max(peakKb, usedKb);
            peakCount = Math.max(peakCount, u.count());
            watchedCpu = Math.max(watchedCpu, u.cpuMillis());
            if (stdout.overflowed) stop = Stop.OUTPUT;
            else if (usedKb > residentMb * 1024L) stop = Stop.MEMORY;
            else if (u.cpuMillis() > limits.killCpuMillis()) stop = Stop.CPU;
            else if ((System.nanoTime() - started) / 1_000_000 > limits.wallMillis()) stop = Stop.WALL;
            if (stop != Stop.NONE) break;
        }
        // Also after a normal end: the program may have left children behind, and they would hold the output open.
        if (!processes.killAll()) throw new CageBroken("a process of the submission survived");
        if (!process.waitFor(5, TimeUnit.SECONDS)) throw new CageBroken("the launcher does not end");
        feeder.join(1000);
        stdout.thread.join(5000);
        stderr.thread.join(5000);

        Report r = Report.parse(Files.exists(report) ? Files.readString(report) : "");
        if (!r.complete()) throw new CageBroken("the launcher left no measurement");       // never guess a time: a verdict depends on it
        if (stop == Stop.NONE && stdout.overflowed) stop = Stop.OUTPUT;
        if (stop == Stop.NONE && Cgroup.oomKills() > oomKillsBefore) stop = Stop.MEMORY;
        return new Outcome(stop, r.exitCode(), Math.max(r.cpuMillis(), watchedCpu), r.wallMillis(), peakKb, peakCount,
                stop == Stop.NONE ? stdout.bytes() : new byte[0], new String(stderr.bytes(), StandardCharsets.UTF_8));
    }

    /**
     * What the launcher wrote: the exit code (a signal is 128 plus its number), the wall time, and the two lines of the shell's "times". The last line is the account of the kernel for the
     * program and all children it waited for, in milliseconds; the watch alone sees only steps of ten.
     */
    record Report(long cpuMillis, long wallMillis, int exitCode, boolean complete) {
        private static final Pattern MINUTES = Pattern.compile("(\\d+)m(\\d+)\\.(\\d{3})s");

        static Report parse(String text) {
            long cpu = -1, wall = -1;
            int exit = 137;                                     // no such line: the launcher itself was stopped
            for (String line : text.split("\n")) {
                if (line.startsWith("exit ")) exit = Integer.parseInt(line.substring(5).trim());
                else if (line.startsWith("wall ")) wall = Long.parseLong(line.substring(5).trim());
                else {
                    Matcher m = MINUTES.matcher(line);
                    long sum = 0;
                    boolean any = false;
                    while (m.find()) {
                        sum += Long.parseLong(m.group(1)) * 60_000 + Long.parseLong(m.group(2)) * 1000 + Long.parseLong(m.group(3));
                        any = true;
                    }
                    if (any) cpu = sum;                         // the later line wins: the children
                }
            }
            return new Report(Math.max(cpu, 0), Math.max(wall, 0), exit, cpu >= 0 && wall >= 0);
        }
    }

    private static void feed(OutputStream stdin, byte[] input) {
        try (stdin) {
            stdin.write(input);
        } catch (IOException e) {
            // A program may end without reading all of its input. That is allowed.
        }
    }

    /** Reads to the end but keeps only the allowed part; a flood of output never reaches the supervisor's memory or a disk. */
    private static final class Collector {
        final Thread thread;
        volatile boolean overflowed;
        private final ByteArrayOutputStream kept = new ByteArrayOutputStream();

        Collector(InputStream in, int limit) {
            thread = Thread.ofVirtual().start(() -> {
                byte[] buffer = new byte[8192];
                try (in) {
                    for (int n; (n = in.read(buffer)) >= 0; ) {
                        int room = limit - kept.size();
                        kept.write(buffer, 0, Math.min(n, room));
                        if (n > room) overflowed = true;
                    }
                } catch (IOException closed) {
                    // The program was killed.
                }
            });
        }

        byte[] bytes() { return kept.toByteArray(); }
    }

    /** The compiler ran as the submission's user, so its output is not trusted: plain files only, no links, bounded in number and size. */
    private Map<String, byte[]> collectClasses() throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        long total = 0;
        try (DirectoryStream<Path> found = Files.newDirectoryStream(out, "*.class")) {
            for (Path p : found) {
                if (!Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) continue;
                total += Files.size(p);
                if (files.size() >= MAX_CLASSES || total > MAX_CLASS_BYTES) throw new IOException("the compiler wrote too much");
                files.put(p.getFileName().toString(), Files.readAllBytes(p));
            }
        }
        return files;
    }

    private void folder(Path p, String mode, boolean forSubmission) throws IOException {
        if (!Files.exists(p)) Files.createDirectory(p);
        // Works without the right to change owners: root owns the folder and is a member of the submission's group.
        if (forSubmission) Files.setAttribute(p, "unix:gid", uid);
        Files.setPosixFilePermissions(p, PosixFilePermissions.fromString(mode));
    }

    private void write(Path p, byte[] content) throws IOException {
        Files.write(p, content);
        Files.setAttribute(p, "unix:gid", uid);
        Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rw-r-----"));
    }

    private static void empty(Path folder) throws IOException {
        try (DirectoryStream<Path> children = Files.newDirectoryStream(folder)) {
            for (Path p : children) Files.delete(p);
        }
    }

    static final class CageBroken extends RuntimeException {
        CageBroken(String message) { super(message); }
    }
}
