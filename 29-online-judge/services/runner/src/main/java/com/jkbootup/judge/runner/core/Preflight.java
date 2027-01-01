package com.jkbootup.judge.runner.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The supervisor looks at its own cage before it accepts work, and refuses to start when a wall is missing. One forgotten line in a deployment
 * file would otherwise turn the sandbox into an ordinary container, and nothing would look different until the day somebody uses it.
 */
public final class Preflight {
    /** Bits 6 (set group id) and 7 (set user id): needed to hand the program to a user with no rights at all. */
    public static final long ALLOWED_CAPABILITIES = 0b1100_0000L;

    public record Facts(boolean noNewPrivileges, int seccompMode, long capabilities, boolean rootReadOnly, Set<String> networkInterfaces,
                        String memoryMax, String pidsMax, boolean sharedMemoryWritable) { }

    private Preflight() { }

    /** @param waived walls that this deployment builds in another way, for example "network" where a pod shares one network */
    public static List<String> openWalls(Facts f, Set<String> waived) {
        List<String> open = new ArrayList<>();
        if (!f.noNewPrivileges()) open.add("privileges: a program could gain rights through a set-user-id file");
        if (f.seccompMode() != 2) open.add("seccomp: no filter on system calls");
        if ((f.capabilities() & ~ALLOWED_CAPABILITIES) != 0) open.add("capabilities: more than set-user-id and set-group-id: 0x" + Long.toHexString(f.capabilities()));
        if (!f.rootReadOnly()) open.add("readonly: the root file system can be written");
        if (f.networkInterfaces().stream().anyMatch(i -> !i.equals("lo") && !isUnusedTunnel(i))) open.add("network: interfaces " + f.networkInterfaces());
        if (f.memoryMax().equals("max")) open.add("memory: no limit on the container");
        if (f.pidsMax().equals("max")) open.add("pids: no limit on the container");
        if (f.sharedMemoryWritable()) open.add("shm: /dev/shm would carry data from one submission to the next");
        open.removeIf(wall -> waived.contains(wall.substring(0, wall.indexOf(':'))));
        return open;
    }

    /** Some kernels create these fallback devices in every new network namespace; they are down and lead nowhere. */
    private static boolean isUnusedTunnel(String name) {
        return name.matches("(tunl|gre|gretap|erspan|ip_vti|ip6_vti|sit|ip6tnl|ip6gre)0");
    }
}
