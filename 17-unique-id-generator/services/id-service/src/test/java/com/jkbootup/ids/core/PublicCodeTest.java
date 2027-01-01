package com.jkbootup.ids.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PublicCodeTest {
    static final byte[] OLD = "an old secret of thirty-two bytes".getBytes(StandardCharsets.UTF_8);
    static final byte[] NEW = "a new secret of thirty-two bytes!".getBytes(StandardCharsets.UTF_8);
    final PublicCode codes = new PublicCode(Map.of('A', OLD));

    @Test
    void everyIdentifierComesBack() {
        Random r = new Random(17);
        for (int i = 0; i < 20_000; i++) {
            long id = r.nextLong();
            assertThat(codes.decode(codes.encode(id))).isEqualTo(id);
        }
        for (long id : new long[] {0, 1, -1, Long.MAX_VALUE, Long.MIN_VALUE}) assertThat(codes.decode(codes.encode(id))).isEqualTo(id);
    }

    @Test
    void neighboursGetDifferentCodesWithNothingInCommon() {
        Set<String> seen = new HashSet<>();
        long changedBits = 0;
        for (long id = 0; id < 20_000; id++) {
            String code = codes.encode(id);
            assertThat(code).matches("A[0-9A-HJKMNP-TV-Z]{13}");
            assertThat(seen.add(code)).isTrue();
            changedBits += Long.bitCount(value(code) ^ value(codes.encode(id + 1)));
        }
        assertThat(changedBits / 20_000.0).isBetween(31.8, 32.2);       // half of the 64 bits, as between two unrelated numbers
    }

    @Test
    void aCodeReadOutLoudMayBeWrittenInAnyCaseAndWithLookAlikes() {
        for (long id = 0; id < 2000; id++) {
            String code = codes.encode(id);
            String heard = "a" + code.substring(1).toLowerCase().replace('0', 'o').replace('1', 'l');
            assertThat(codes.decode(heard)).isEqualTo(id);
        }
    }

    @Test
    void oldCodesStayValidAfterANewKeyIsBroughtIn() {
        String old = codes.encode(4711);
        PublicCode both = new PublicCode(Map.of('A', OLD, 'B', NEW));
        assertThat(both.decode(old)).isEqualTo(4711);
        assertThat(both.encode(4711)).startsWith("B").isNotEqualTo("B" + old.substring(1));
    }

    @Test
    void textThatCannotBeACodeIsRefused() {
        for (String bad : new String[] {null, "", "A123", "Z0000000000000", "AU000000000000", "AZ000000000000", "A00000000000000"})
            assertThatIllegalArgumentException().isThrownBy(() -> codes.decode(bad));
        assertThatIllegalArgumentException().isThrownBy(() -> new PublicCode(Map.of('A', new byte[31])));
        assertThatIllegalArgumentException().isThrownBy(() -> new PublicCode(Map.of('a', OLD)));
        assertThatIllegalArgumentException().isThrownBy(() -> new PublicCode(Map.of()));
    }

    static long value(String code) {
        long v = 0;
        for (char c : code.substring(1).toCharArray()) v = v << 5 | "0123456789ABCDEFGHJKMNPQRSTVWXYZ".indexOf(c);
        return v;
    }
}
