package com.jkbootup.locks.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class AccessTest {
    @Test
    void aTokenOpensOnlyItsOwnPartOfTheNames() {
        Access a = new Access("ops:operations-token-1:*,billing:billing-token-0001:billing/");
        assertTrue(a.client("Bearer operations-token-1").mayUse("anything"));
        Access.Client billing = a.client("Bearer billing-token-0001");
        assertEquals("billing", billing.name());
        assertTrue(billing.mayUse("billing/run"));
        assertFalse(billing.mayUse("billingx"));
        assertNull(a.client("Bearer wrong"));
        assertNull(a.client(null));
        assertNull(a.client("Basic operations-token-1"));
    }

    @Test
    void aShortTokenIsNotAccepted() {
        assertThrows(IllegalArgumentException.class, () -> new Access("ops:short:*"));
        assertThrows(IllegalArgumentException.class, () -> new Access(""));
    }
}
