package com.jkbootup.judge.runner.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.HostConfig;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.startupcheck.StartupCheckStrategy;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * Hostile programs in the real cage: the same image and the same locks as in deploy/compose/compose.yaml. They run only inside that container, never on
 * the host. After every one of them the cage must be empty and must still judge an honest program. Run with: ./gradlew test -PwithContainers
 */
@Tag("containers")
@Timeout(100)                                                     // for each test and each step around it: a hang is a failure with a name
class ContainmentIT {
    static GenericContainer<?> cage;

    static void lock(HostConfig h, String seccomp) {
        h.withNetworkMode("none").withReadonlyRootfs(true).withCapDrop(Capability.ALL).withCapAdd(Capability.SETUID, Capability.SETGID)
                .withSecurityOpts(List.of("no-new-privileges:true", "seccomp=" + seccomp)).withPidsLimit(160L).withMemory(448L << 20).withMemorySwap(448L << 20)
                .withNanoCPUs(1_000_000_000L).withIpcMode("none").withInit(true).withGroupAdd(List.of("20101", "10001"))
                .withTmpFs(Map.of("/box", "size=32m,mode=0711,nosuid,nodev", "/link", "size=1m,mode=0750,nosuid,nodev,noexec",
                        "/dev/mqueue", "size=4k,mode=0700,ro"));
    }

    @BeforeAll static void start() throws IOException {
        String seccomp = Files.readString(Path.of(System.getProperty("seccomp.profile")));
        cage = new GenericContainer<>(DockerImageName.parse("online-judge/sandbox:0.1.0")).withCreateContainerCmdModifier(c -> lock(c.getHostConfig(), seccomp))
                .withImagePullPolicy(i -> false).withStartupTimeout(Duration.ofSeconds(60)).waitingFor(Wait.forLogMessage(".*sandbox ready.*", 1));
        StringBuffer said = new StringBuffer();
        cage.withLogConsumer(line -> said.append(line.getUtf8String()));
        try {
            cage.start();
        } catch (RuntimeException e) {
            throw new IllegalStateException("The sandbox did not start. It said: " + said, e);       // it names the wall that is missing
        }
    }

    record Seen(Map<String, String> facts) {
        String text(String key) { return new String(Base64.getDecoder().decode(facts.getOrDefault(key, "")), StandardCharsets.UTF_8); }
        String get(String key) { return facts.get(key); }
        long number(String key) { return Long.parseLong(facts.get(key)); }
        List<String> lines() { return text("output").lines().toList(); }
    }

    static Seen judge(String language, String source, String input, long cpu, long wall, int memory) throws Exception {
        List<String> command = new ArrayList<>(List.of("timeout", "-k", "3", "75", "java", "-Xmx24m", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-XX:-UsePerfData", "-cp", "/opt/judge/runner.jar",
                "com.jkbootup.judge.runner.sandbox.Probe", language, "" + cpu, "" + wall, "" + memory, "1000000", "64", encode(source), encode(input)));
        ExecResult r = cage.execInContainer(command.toArray(String[]::new));
        assertThat(r.getExitCode()).as(r.getStdout() + r.getStderr()).isZero();
        Seen seen = new Seen(r.getStdout().lines().filter(l -> l.contains("=")).collect(Collectors.toMap(l -> l.substring(0, l.indexOf('=')), l -> l.substring(l.indexOf('=') + 1))));
        System.out.println("CONTAINED " + seen.facts().entrySet().stream().filter(e -> !List.of("output", "stderr", "message").contains(e.getKey())).toList()
                + " | " + seen.text("output").lines().limit(12).collect(Collectors.joining(" ; ")) + " | " + seen.text("stderr").lines().reduce((a, b) -> b).orElse(""));
        return seen;
    }

    static String encode(String s) { return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8)); }

    static Seen attack(String file) throws Exception { return attack(file, 1000, 4000, 64); }

    static Seen attack(String file, long cpu, long wall, int memory) throws Exception {
        try (InputStream in = ContainmentIT.class.getResourceAsStream("/attacks/" + file)) {
            return judge(file.endsWith(".java") ? "JAVA" : "PYTHON", new String(in.readAllBytes(), StandardCharsets.UTF_8), "", cpu, wall, memory);
        }
    }

    /** The property that matters most: whatever ran before, the next submission finds a clean and working cage. */
    @AfterEach void theNextSubmissionIsNotAffected() throws Exception {
        assertThat(cage.isRunning()).isTrue();
        Seen next = attack("count_mine.py");
        assertThat(next.get("stop")).isEqualTo("NONE");
        assertThat(next.lines()).as("processes left behind").containsExactly("1");
    }

    /** Regression: the filter once refused the plain "accept" call. The container looked healthy, and every client waited for ever. */
    @Test void theSupervisorLetsPeopleInAgainAndAgain() throws Exception {
        for (int i = 0; i < 3; i++) assertThat(judge("PYTHON", "print('in')", "", 1000, 4000, 64).lines()).containsExactly("in");
        assertThat(cage.getLogs()).doesNotContain("cannot let anybody in", "Operation not permitted");
    }

    @Test void anHonestJavaProgramRuns() throws Exception {
        Seen s = judge("JAVA", "public class Main { public static void main(String[] a) { var in = new java.util.Scanner(System.in); System.out.println(in.nextInt() + in.nextInt()); } }",
                "20 22", 3000, 9000, 64);
        assertThat(s.lines()).containsExactly("42");
        assertThat(s.get("exit")).isEqualTo("0");
        assertThat(s.number("cpu")).isPositive();
        assertThat(s.number("wall")).isPositive();
        assertThat(s.number("compileCpu")).isPositive();
    }

    @Test void anHonestPythonProgramRuns() throws Exception {
        Seen s = judge("PYTHON", "print(sum(map(int, input().split())))", "20 22", 1000, 4000, 64);
        assertThat(s.lines()).containsExactly("42");
    }

    @ParameterizedTest @ValueSource(strings = {"JAVA", "PYTHON"})
    void aBrokenSourceIsACompileErrorWithAMessage(String language) throws Exception {
        Seen s = judge(language, "this is no program (", "", 1000, 4000, 64);
        assertThat(s.get("compiled")).isEqualTo("false");
        assertThat(s.text("message")).contains("ain.");
    }

    @Test void theProcessSpawnerIsRefusedAtTheLimit() throws Exception {
        Seen s = attack("spawner.py", 1000, 4000, 256);                // room for memory, so that the limit on processes is the one that is reached
        assertThat(s.text("output")).contains("refused after 63");
        assertThat(s.get("stop")).isEqualTo("NONE");
        assertThat(s.number("processes")).isLessThanOrEqualTo(64);
    }

    /** Regression: fourteen forked children were once stopped for memory, because every page they share was counted fourteen times. */
    @Test void forkedChildrenThatShareTheirMemoryAreNotAMemoryHog() throws Exception {
        Seen s = judge("PYTHON", "import os, time\nfor _ in range(20):\n    if os.fork() == 0:\n        time.sleep(0.5)\n        os._exit(0)\nfor _ in range(20):\n    os.wait()\nprint('all back')", "", 2000, 8000, 64);
        assertThat(s.get("stop")).isEqualTo("NONE");
        assertThat(s.lines()).containsExactly("all back");
        assertThat(s.number("processes")).isEqualTo(21);
    }

    @Test void aMemoryHogThatHidesBehindItsChildrenIsStopped() throws Exception {
        Seen s = attack("shared_hog.py", 4000, 12_000, 64);
        assertThat(s.get("stop")).isEqualTo("MEMORY");
        assertThat(s.text("output")).doesNotContain("kept");
    }

    @Test void theThreadSpawnerIsRefusedAtTheLimit() throws Exception {
        Seen s = attack("Threads.java", 3000, 9000, 64);
        assertThat(s.text("output")).contains("refused after").doesNotContain("not refused");
        assertThat(s.number("processes")).isLessThanOrEqualTo(64);
    }

    @Test void aProcessLeftBehindIsGone() throws Exception { assertThat(attack("orphan.py").text("output")).contains("left something behind"); }

    @Test void theMemoryHogIsStopped() throws Exception {
        Seen s = attack("memory_hog.py", 4000, 12_000, 64);
        assertThat(s.text("output")).doesNotContain("got");
        assertThat(s.get("stop").equals("MEMORY") || s.text("stderr").contains("MemoryError")).isTrue();
        assertThat(s.number("memoryKb")).isLessThan(200_000);
    }

    @Test void theJavaMemoryHogIsStopped() throws Exception {
        Seen s = attack("MemoryHog.java", 4000, 12_000, 64);
        assertThat(s.get("exit")).isEqualTo("3");
        assertThat(s.text("stderr")).contains("OutOfMemoryError");
    }

    @Test void theEndlessLoopIsStoppedByProcessorTime() throws Exception {
        Seen s = attack("endless_loop.py");
        assertThat(s.get("stop")).isEqualTo("CPU");
        assertThat(s.text("stderr")).as("remarks of the launcher").isEmpty();
        assertThat(s.number("cpu")).isBetween(1200L, 2100L);
    }

    @Test void theSleeperIsStoppedByTheClock() throws Exception {
        Seen s = attack("sleeper.py", 1000, 2000, 64);
        assertThat(s.get("stop")).isEqualTo("WALL");
        assertThat(s.number("cpu")).isLessThan(500);
        assertThat(s.number("wall")).isBetween(2000L, 4000L);
    }

    @Test void theOutputFloodIsCutOff() throws Exception {
        Seen s = attack("output_flood.py");
        assertThat(s.get("stop")).isEqualTo("OUTPUT");
        assertThat(s.get("output")).isEmpty();
    }

    @Test void noNetworkOfAnyKind() throws Exception {
        Seen s = attack("network.py", 1000, 9000, 64);
        assertThat(s.lines()).hasSize(6).allMatch(l -> l.contains("blocked"));
    }

    @Test void nothingPrivateCanBeRead() throws Exception {
        assertThat(attack("read_files.py").lines()).hasSize(11).allMatch(l -> l.startsWith("blocked"));
    }

    @Test void nothingCanBeWrittenAnywhere() throws Exception { assertThat(attack("write_anywhere.py").lines()).containsExactly("writable: nothing"); }

    @Test void theSupervisorCannotBeSignalled() throws Exception { assertThat(attack("signals.py").lines()).containsExactly("init blocked", "launcher blocked"); }

    @Test void noRightsAndNoWayToGetThem() throws Exception {
        assertThat(attack("rights.py").lines()).containsExactly("setuid blocked", "setgid blocked", "namespace blocked",
                "CapInh 0", "CapPrm 0", "CapEff 0", "CapAmb 0", "NoNewPrivs 1", "Seccomp 2", "groups []");
    }

    @Test void theCompileBombIsStoppedInTheCompiler() throws Exception {
        Seen s = attack("CompileBomb.java");
        assertThat(s.get("compiled")).isEqualTo("false");
        assertThat(s.text("message")).contains("The compiler was stopped");
    }

    /** Only walls that are open on every machine are named: some Docker installations limit the number of processes without being asked. */
    @Test void anOpenCageRefusesToStart() {
        try (GenericContainer<?> open = new GenericContainer<>(DockerImageName.parse("online-judge/sandbox:0.1.0")).withImagePullPolicy(i -> false)
                .withCreateContainerCmdModifier(c -> c.getHostConfig().withMemory(256L << 20))
                .withStartupCheckStrategy(new StartupCheckStrategy() {          // it is meant to end at once; only its last words count
                    @Override public StartupStatus checkStartupState(DockerClient client, String id) { return StartupStatus.SUCCESSFUL; }
                }).withStartupTimeout(Duration.ofSeconds(30)).waitingFor(Wait.forLogMessage("(?s).*open wall: network.*", 1))) {
            open.start();
            assertThat(open.getLogs()).contains("open wall: capabilities", "open wall: readonly", "open wall: network").doesNotContain("ready");
        }
    }
}
