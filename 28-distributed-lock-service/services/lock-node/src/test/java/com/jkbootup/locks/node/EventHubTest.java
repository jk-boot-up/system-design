package com.jkbootup.locks.node;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jkbootup.locks.table.LockEvent;

import org.junit.jupiter.api.Test;

class EventHubTest {
    private static LockEvent event(long n) {
        return new LockEvent(n, LockEvent.Type.GRANTED, "a", "s", "o", 1, n);
    }

    @Test
    void aWatcherContinuesWhereItStopped() throws InterruptedException {
        EventHub hub = new EventHub(10);
        for (int i = 1; i <= 5; i++) hub.publish(event(i));
        EventHub.Batch b = hub.after(3, 0);
        assertFalse(b.gap());
        assertEquals(2, b.events().size());
        assertEquals(5, b.last());
    }

    @Test
    void aWatcherThatFellTooFarBehindIsTold() throws InterruptedException {
        EventHub hub = new EventHub(3);
        for (int i = 1; i <= 10; i++) hub.publish(event(i));
        assertTrue(hub.after(2, 0).gap());
        assertFalse(hub.after(7, 0).gap());
        hub.reset(50);
        assertTrue(hub.after(10, 0).gap(), "a snapshot hides what happened in between");
    }

    @Test
    void waitingEndsWhenAnEventArrives() throws Exception {
        EventHub hub = new EventHub(3);
        Thread t = Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                return;
            }
            hub.publish(event(1));
        });
        assertEquals(1, hub.after(0, 5_000).events().size());
        t.join();
    }
}
