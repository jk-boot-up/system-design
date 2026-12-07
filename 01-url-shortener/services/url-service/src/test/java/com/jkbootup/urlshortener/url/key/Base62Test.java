package com.jkbootup.urlshortener.url.key;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class Base62Test {
    @Test
    void encodesWithFixedWidth() {
        assertEquals("0000000", Base62.encode(0, 7));
        assertEquals("000000z", Base62.encode(61, 7));
        assertEquals("0000010", Base62.encode(62, 7));
    }

    @Test
    void decodeInvertsEncode() {
        for (long v : new long[] {0, 61, 62, 123_456_789L, 3_521_614_606_207L}) {
            assertEquals(v, Base62.decode(Base62.encode(v, 7)));
        }
    }

    @Test
    void rejectsValuesThatDoNotFit() {
        assertThrows(IllegalArgumentException.class, () -> Base62.encode(3_521_614_606_208L, 7));
        assertThrows(IllegalArgumentException.class, () -> Base62.decode("ab-"));
    }
}
