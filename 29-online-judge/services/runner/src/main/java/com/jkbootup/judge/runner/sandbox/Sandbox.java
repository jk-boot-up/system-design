package com.jkbootup.judge.runner.sandbox;

import com.jkbootup.judge.runner.core.Language;
import com.jkbootup.judge.runner.core.Preflight;
import com.jkbootup.judge.runner.wire.Wire;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The supervisor in the locked container. It has no network, no password and no address of any other service: all it can do is answer the agent
 * over one socket file. One conversation at a time, so one container never holds two people's programs together.
 */
public final class Sandbox {
    private Sandbox() { }

    public static void main(String[] args) throws Exception {
        Path socket = Path.of(env("JUDGE_SOCKET", "/link/sandbox.sock"));
        int uid = Integer.parseInt(env("JUDGE_SUBMISSION_UID", "20101")), agentGid = Integer.parseInt(env("JUDGE_AGENT_GID", "10001"));
        Set<String> waived = Stream.of(env("JUDGE_PREFLIGHT_WAIVE", "").split(",")).map(String::trim).collect(Collectors.toSet());
        List<String> open = Preflight.openWalls(facts(), waived);
        if (!open.isEmpty()) {
            open.forEach(w -> log("REFUSING TO START, open wall: " + w));
            System.exit(78);
        }
        Cage cage = new Cage(Path.of(env("JUDGE_BOX", "/box")), Path.of(env("JUDGE_LAUNCHER", "/opt/judge/launch.sh")), uid);
        Files.deleteIfExists(socket);
        try (ServerSocketChannel server = ServerSocketChannel.open(StandardProtocolFamily.UNIX)) {
            server.bind(UnixDomainSocketAddress.of(socket));
            Files.setAttribute(socket, "unix:gid", agentGid);
            Files.setPosixFilePermissions(socket, PosixFilePermissions.fromString("rw-rw----"));      // the agent's group, never the submission
            log("ready; submissions run as user " + uid);
            new AcceptLoop<>(server::accept, peer -> {
                try (peer) {
                    serve(peer, cage);
                } catch (EOFException done) {
                    // The agent hung up: normal end of a conversation.
                } catch (IOException e) {
                    log("conversation ended: " + e.getMessage());
                }
                cage.reset();
            }, Thread::sleep, Sandbox::log).run();
        } catch (Cage.CageBroken e) {
            log("LEAVING, the cage cannot be cleaned: " + e.getMessage());
            System.exit(70);                                    // the restart policy brings back an empty container
        } catch (AcceptLoop.Deaf e) {
            log("LEAVING, nobody can be let in: " + e.getCause());
            System.exit(71);
        }
    }

    private static void serve(SocketChannel peer, Cage cage) throws IOException, InterruptedException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(Channels.newInputStream(peer)));
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Channels.newOutputStream(peer), 64 * 1024));
        while (true) {
            switch (in.readByte()) {
                case Wire.PING -> out.writeByte(Wire.PING);
                case Wire.COMPILE -> {
                    Language language = Language.valueOf(Wire.text(in));
                    Wire.compiled(out, cage.compile(language, Wire.bytes(in)));
                }
                case Wire.LOAD -> {
                    Language language = Language.valueOf(Wire.text(in));
                    cage.load(language, Wire.files(in));
                    out.writeByte(Wire.LOAD);
                }
                case Wire.RUN -> Wire.outcome(out, cage.run(Wire.limits(in), Wire.bytes(in)));
                default -> throw new IOException("unknown operation");
            }
            out.flush();
        }
    }

    static Preflight.Facts facts() throws IOException {
        boolean noNewPrivileges = false;
        int seccomp = 0;
        long capabilities = -1;
        for (String line : Files.readAllLines(Path.of("/proc/self/status"))) {
            String value = line.substring(line.indexOf(':') + 1).trim();
            if (line.startsWith("NoNewPrivs:")) noNewPrivileges = value.equals("1");
            else if (line.startsWith("Seccomp:")) seccomp = Integer.parseInt(value);
            else if (line.startsWith("CapEff:")) capabilities = Long.parseUnsignedLong(value, 16);
        }
        boolean rootReadOnly = Files.readAllLines(Path.of("/proc/self/mounts")).stream().map(l -> l.split(" "))
                .filter(f -> f[1].equals("/")).reduce((a, b) -> b).map(f -> List.of(f[3].split(",")).contains("ro")).orElse(false);
        Set<String> interfaces = new TreeSet<>();
        for (String line : Files.readAllLines(Path.of("/proc/net/dev"))) {
            if (line.contains(":")) interfaces.add(line.substring(0, line.indexOf(':')).trim());
        }
        Path shm = Path.of("/dev/shm");
        boolean shared = Files.isDirectory(shm) && PosixFilePermissions.toString(Files.getPosixFilePermissions(shm)).charAt(7) == 'w'
                && Files.isWritable(shm);
        return new Preflight.Facts(noNewPrivileges, seccomp, capabilities, rootReadOnly, interfaces, Cgroup.limit("memory.max"), Cgroup.limit("pids.max"), shared);
    }

    private static String env(String name, String otherwise) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? otherwise : v;
    }

    static void log(String message) { System.out.println(java.time.Instant.now() + " sandbox " + message); }
}
