package com.jkbootup.urlshortener.url.key;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigInteger;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class KeyScramblerTest {
    private final KeyScrambler scrambler = new KeyScrambler();

    @Test
    void multiplierIsCoprimeToTheKeySpace() {
        assertEquals(BigInteger.ONE, BigInteger.valueOf(KeyScrambler.MULTIPLIER).gcd(BigInteger.valueOf(KeyScrambler.KEY_SPACE)));
        assertEquals(KeyScrambler.KEY_SPACE, BigInteger.valueOf(62).pow(7).longValueExact());
    }

    @Test
    void keysAreSevenCharactersAndUniqueForOneMillionConsecutiveIds() {
        Set<String> seen = new HashSet<>();
        for (long id = 0; id < 1_000_000; id++) {
            String key = scrambler.keyFor(id);
            assertEquals(7, key.length());
            assertTrue(seen.add(key), "collision at id " + id);
        }
    }

    @Test
    void roundTripsAtTheEdgesOfTheKeySpace() {
        for (long id : new long[] {0, 1, 9_999, 10_000, KeyScrambler.KEY_SPACE / 2, KeyScrambler.KEY_SPACE - 1}) {
            assertEquals(id, scrambler.idFor(scrambler.keyFor(id)));
        }
    }

    @Test
    void consecutiveIdsDoNotGiveSimilarKeys() {
        assertNotEquals(scrambler.keyFor(1).substring(0, 3), scrambler.keyFor(2).substring(0, 3));
    }

    @Test
    void rejectsIdsOutsideTheKeySpace() {
        assertThrows(IllegalArgumentException.class, () -> scrambler.keyFor(-1));
        assertThrows(IllegalArgumentException.class, () -> scrambler.keyFor(KeyScrambler.KEY_SPACE));
    }
}
