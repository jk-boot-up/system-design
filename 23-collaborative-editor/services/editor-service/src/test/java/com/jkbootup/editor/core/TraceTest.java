package com.jkbootup.editor.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.editor.session.Wire;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The algorithm exists twice: here and in the browser. The files in {@code src/test/resources/traces} hold recorded sessions with the text that must
 * come out; the JavaScript tests replay the same files. Set the environment variable WRITE_TRACES=true to write them anew.
 */
class TraceTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @ParameterizedTest
    @CsvSource({"two-writers,2,101", "five-writers,5,102", "nine-writers,9,103"})
    void theRecordedSessionGivesTheRecordedText(String name, int people, long seed) throws IOException {
        SplittableRandom r = new SplittableRandom(seed);
        List<LocalEditor> editors = new ArrayList<>();
        int[] read = new int[people];
        for (int i = 0; i < people; i++) editors.add(new LocalEditor(new Replica(), i + 1, () -> 0));
        List<Update> log = new ArrayList<>();
        Replica server = new Replica();
        ObjectNode trace = JSON.createObjectNode();
        var updates = trace.putArray("updates");
        var texts = trace.putArray("texts");
        while (log.size() < 700) {
            int who = r.nextInt(people);
            for (int to = read[who] + r.nextInt(log.size() - read[who] + 1); read[who] < to; read[who]++) editors.get(who).replica().receive(log.get(read[who]));
            Update u = ConvergenceTest.randomEdit(editors.get(who), r);
            if (u == null) continue;
            log.add(u);
            server.receive(u);
            var n = updates.addObject().put("site", u.site());
            var ops = n.putArray("ops");
            u.ops().forEach(op -> ops.add(Wire.op(op)));
            if (log.size() % 50 == 0) texts.addObject().put("after", log.size()).put("text", server.text());
        }
        assertThat(server.waiting()).isZero();
        Path file = Path.of("src/test/resources/traces/" + name + ".json");
        if ("true".equals(System.getenv("WRITE_TRACES"))) Files.writeString(file, ascii(trace.toString().replace("{\"site\"", "\n{\"site\"")) + "\n");
        assertThat(JSON.readTree(Files.readString(file))).isEqualTo(trace);
    }

    /** Random edits may cut a character pair in two, and half a pair has no form in UTF-8; as an escape it is kept exactly. */
    private static String ascii(String json) {
        StringBuilder out = new StringBuilder(json.length());
        for (char c : json.toCharArray()) out.append(c < 128 ? String.valueOf(c) : String.format("\\u%04x", (int) c));
        return out.toString();
    }
}
