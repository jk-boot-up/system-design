package com.jkbootup.metrics.shop;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Stands in for a pager or a chat: keeps what the alert router sends. A repeat of the same key is counted, not shown again. */
final class Inbox {
    private final Set<String> keys = new HashSet<>();
    private final List<String> messages = new ArrayList<>();
    private int repeats;
    private boolean broken;

    synchronized boolean receive(String key, String body) {
        if (broken) return false;
        if (key != null && !keys.add(key)) repeats++;
        else messages.add(body);
        return true;
    }

    synchronized void broken(boolean b) {
        broken = b;
    }

    synchronized void clear() {
        messages.clear();
        keys.clear();
        repeats = 0;
    }

    synchronized String json() {
        return "{\"count\":" + messages.size() + ",\"repeats\":" + repeats + ",\"messages\":[" + String.join(",\n", messages) + "]}";
    }
}
