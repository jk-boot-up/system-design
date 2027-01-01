package com.jkbootup.judge.runner.sandbox;

import com.jkbootup.judge.runner.agent.SandboxClient;
import com.jkbootup.judge.runner.core.Language;
import com.jkbootup.judge.runner.core.Limits;
import com.jkbootup.judge.runner.core.Outcome;
import com.jkbootup.judge.runner.wire.Wire;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;

/**
 * Sends one program through the supervisor from inside the container and prints the facts, one per line. The containment tests use it with
 * "docker exec", so they test the same path as the agent does.
 *   Probe &lt;language&gt; &lt;cpu ms&gt; &lt;wall ms&gt; &lt;memory MB&gt; &lt;output bytes&gt; &lt;processes&gt; &lt;source, base64&gt; &lt;input, base64&gt;
 */
public final class Probe {
    private Probe() { }

    public static void main(String[] a) throws Exception {
        Language language = Language.valueOf(a[0]);
        Limits limits = new Limits(Long.parseLong(a[1]), Long.parseLong(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4]), Integer.parseInt(a[5]));
        try (SandboxClient sandbox = SandboxClient.connect(Path.of("/link/sandbox.sock"))) {
            Wire.Compiled c = sandbox.compile(language, Base64.getDecoder().decode(a[6]));
            System.out.println("compiled=" + c.ok());
            System.out.println("compileCpu=" + c.cpuMillis());
            System.out.println("message=" + base64(c.message()));
            if (!c.ok()) return;
            sandbox.load(language, c.files());
            Outcome o = sandbox.run(limits, a.length > 7 ? Base64.getDecoder().decode(a[7]) : new byte[0]);
            System.out.println("stop=" + o.stop());
            System.out.println("exit=" + o.exitCode());
            System.out.println("cpu=" + o.cpuMillis());
            System.out.println("wall=" + o.wallMillis());
            System.out.println("memoryKb=" + o.memoryKb());
            System.out.println("processes=" + o.peakProcesses());
            System.out.println("stderr=" + base64(o.stderr()));
            System.out.println("output=" + Base64.getEncoder().encodeToString(o.output()));
        }
    }

    private static String base64(String s) { return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8)); }
}
