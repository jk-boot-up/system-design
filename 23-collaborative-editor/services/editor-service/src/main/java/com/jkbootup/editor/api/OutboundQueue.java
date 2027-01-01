package com.jkbootup.editor.api;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * What waits to be sent to one editor. A phone in a tunnel must not make a server keep megabytes for it, nor hold up everybody else. So the queue has
 * a limit, and who falls behind that far is cut off: coming back with "I have seen everything up to 812" is cheaper than keeping the backlog here.
 */
public final class OutboundQueue {
    private final int maxMessages;
    private final long maxChars;
    private final Deque<String> waiting = new ArrayDeque<>();
    private long chars;
    private boolean closed;

    public OutboundQueue(int maxMessages, long maxChars) {
        this.maxMessages = maxMessages;
        this.maxChars = maxChars;
    }

    /** False if the limit is reached. One big message is always let in when nothing waits, or a large document could never be opened. */
    public synchronized boolean offer(String message) {
        if (closed) return true;
        if (!waiting.isEmpty() && (waiting.size() >= maxMessages || chars + message.length() > maxChars)) return false;
        waiting.add(message);
        chars += message.length();
        notifyAll();
        return true;
    }

    /** Waits for the next message; null when closed. */
    public synchronized String take() throws InterruptedException {
        while (waiting.isEmpty() && !closed) wait();
        if (closed) return null;
        String m = waiting.poll();
        chars -= m.length();
        return m;
    }

    public synchronized void close() {
        closed = true;
        waiting.clear();
        chars = 0;
        notifyAll();
    }

    public synchronized int size() {
        return waiting.size();
    }
}
