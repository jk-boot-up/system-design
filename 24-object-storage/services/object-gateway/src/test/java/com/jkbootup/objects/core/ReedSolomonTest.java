package com.jkbootup.objects.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ReedSolomonTest {
    private static byte[][] shards(ReedSolomon rs, byte[] data, int len) {
        byte[][] all = new byte[rs.total()][];
        for (int i = 0; i < rs.k; i++) all[i] = Arrays.copyOfRange(data, i * len, (i + 1) * len);
        System.arraycopy(rs.encode(data, len), 0, all, rs.k, rs.m);
        return all;
    }

    @Test
    void theFieldHasInversesAndDistributes() {
        for (int a = 1; a < 256; a++) {
            assertThat(GaloisField.multiply(a, GaloisField.inverse(a))).isEqualTo(1);
            for (int b = 0; b < 256; b++) {
                int c = (a * 31 + b * 7) & 0xff;
                assertThat(GaloisField.multiply(a, b ^ c)).isEqualTo(GaloisField.multiply(a, b) ^ GaloisField.multiply(a, c));
            }
        }
        assertThatThrownBy(() -> GaloisField.inverse(0)).isInstanceOf(ArithmeticException.class);
    }

    @Test
    void multiplicationMatchesTheSchoolbookMethod() {
        for (int a = 0; a < 256; a++) for (int b = 0; b < 256; b++) {
            int product = 0;
            for (int bit = 0; bit < 8; bit++) if ((b >> bit & 1) == 1) product ^= a << bit;
            for (int bit = 14; bit >= 8; bit--) if ((product >> bit & 1) == 1) product ^= 0x11D << (bit - 8);
            assertThat(GaloisField.multiply(a, b)).isEqualTo(product);
        }
    }

    /** Not a sample: every set of losses that the code promises to survive. */
    @ParameterizedTest
    @CsvSource({"1,2", "4,2", "6,3", "10,4", "2,1"})
    void everyLossOfUpToMShardsIsRepaired(int k, int m) {
        ReedSolomon rs = new ReedSolomon(k, m);
        int len = 97;
        byte[] data = new byte[k * len];
        new Random(42).nextBytes(data);
        byte[][] whole = shards(rs, data, len);
        int cases = 0;
        for (int lost = 0; lost < 1 << rs.total(); lost++) {
            if (Integer.bitCount(lost) > m) continue;
            byte[][] left = whole.clone();
            for (int i = 0; i < rs.total(); i++) if ((lost >> i & 1) == 1) left[i] = null;
            rs.reconstruct(left, len);
            assertThat(Arrays.deepEquals(left, whole)).isTrue();
            cases++;
        }
        assertThat(cases).isGreaterThan(1);
    }

    @Test
    void oneLossTooManyIsRefusedAndNotGuessed() {
        ReedSolomon rs = new ReedSolomon(4, 2);
        byte[][] left = shards(rs, new byte[40], 10);
        left[0] = left[3] = left[5] = null;
        assertThatThrownBy(() -> rs.reconstruct(left, 10)).isInstanceOf(IllegalStateException.class).hasMessageContaining("3 shards left");
    }

    @Test
    void theDataShardsAreTheDataItself() {
        ReedSolomon rs = new ReedSolomon(4, 2);
        for (int r = 0; r < 4; r++) for (int c = 0; c < 4; c++) assertThat(rs.row(r)[c]).isEqualTo(r == c ? 1 : 0);
        assertThat(rs.row(4)).doesNotContain(0);
        assertThat(rs.row(5)).doesNotContain(0);
    }

    @Test
    void withOneDataShardTheParityIsACopy() {
        byte[] data = {3, 1, 4, 1, 5, 9};
        for (byte[] copy : new ReedSolomon(1, 2).encode(data, 6)) assertThat(copy).isEqualTo(data);
    }

    /** The example that the walkthrough shows, so the numbers there are the numbers of the code. */
    @Test
    void theExampleOfTheWalkthrough() {
        ReedSolomon rs = new ReedSolomon(4, 2);
        byte[][] all = shards(rs, new byte[] {'D', 'A', 'T', 'A'}, 1);
        System.out.println("rows " + Arrays.toString(rs.row(4)) + " " + Arrays.toString(rs.row(5)) + " parity " + (all[4][0] & 0xff) + " " + (all[5][0] & 0xff));
        all[1] = null; all[2] = null;
        rs.reconstruct(all, 1);
        assertThat(all[1][0]).isEqualTo((byte) 'A');
        assertThat(all[2][0]).isEqualTo((byte) 'T');
    }
}
