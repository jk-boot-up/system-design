package com.jkbootup.judge.runner.wire;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.judge.runner.core.Limits;
import com.jkbootup.judge.runner.core.Outcome;
import com.jkbootup.judge.runner.core.Stop;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WireTest {
    interface Writing { void to(DataOutputStream out) throws IOException; }

    static DataInputStream written(Writing w) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        w.to(new DataOutputStream(b));
        return new DataInputStream(new ByteArrayInputStream(b.toByteArray()));
    }

    @Test void whatIsWrittenIsRead() throws IOException {
        Outcome o = new Outcome(Stop.MEMORY, 137, 12, 34, 56, 7, new byte[] {1, 2}, "é");
        Outcome back = Wire.outcome(written(out -> Wire.outcome(out, o)));
        assertThat(back).usingRecursiveComparison().isEqualTo(o);
        Limits l = new Limits(1, 2, 3, 4, 5);
        assertThat(Wire.limits(written(out -> Wire.limits(out, l)))).isEqualTo(l);
        assertThat(Wire.files(written(out -> Wire.files(out, Map.of("Main$1.class", new byte[] {9}))))).containsOnlyKeys("Main$1.class");
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, Wire.MAX_FIELD + 1, Integer.MAX_VALUE})
    void aLengthThatIsTooLargeReservesNoMemory(int length) throws IOException {
        DataInputStream in = written(out -> out.writeInt(length));
        assertThatThrownBy(() -> Wire.bytes(in)).isInstanceOf(IOException.class).hasMessageContaining("refused");
    }

    @ParameterizedTest
    @ValueSource(strings = {"../launch.sh", "/etc/passwd", "a/b.class", "..", "", ".hidden", "a..b", "a b"})
    void aFileNameCannotLeaveTheFolder(String name) throws IOException {
        DataInputStream in = written(out -> Wire.files(out, Map.of(name, new byte[0])));
        assertThatThrownBy(() -> Wire.files(in)).isInstanceOf(IOException.class);
    }
}
