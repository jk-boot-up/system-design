package com.jkbootup.auction.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.BiFunction;

/**
 * One queue per key, drained by at most one worker at a time, many items per turn.
 *
 * <p>The batch is never waited for. While one batch is being committed, the next items gather by themselves: an idle key gets
 * batches of one and the lowest delay, a hot key gets larger batches exactly when it needs them.
 *
 * <p>All changes to a mailbox happen inside {@code ConcurrentHashMap.compute}, which locks that key only. That makes "the queue is
 * empty, so remove it" and "add an item" impossible to interleave, and idle keys use no memory.
 */
public final class Mailboxes<K, C, R> {
    /** The queue of this key is full: the caller should be told to come back, not made to wait longer. */
    public static final class FullException extends RuntimeException {
        FullException() { super("mailbox is full", null, false, false); }
    }

    private record Item<C, R>(C command, CompletableFuture<R> reply) { }

    private final ConcurrentHashMap<K, ArrayDeque<Item<C, R>>> boxes = new ConcurrentHashMap<>();
    private final Executor workers;
    private final int maxBatch;
    private final int capacity;
    private final BiFunction<K, List<C>, List<R>> handler;

    /** @param handler takes a batch in order of arrival and returns one reply per command, in the same order */
    public Mailboxes(Executor workers, int maxBatch, int capacity, BiFunction<K, List<C>, List<R>> handler) {
        if (maxBatch < 1 || capacity < 1) throw new IllegalArgumentException("maxBatch and capacity must be positive");
        this.workers = workers;
        this.maxBatch = maxBatch;
        this.capacity = capacity;
        this.handler = handler;
    }

    public CompletableFuture<R> submit(K key, C command) {
        var item = new Item<C, R>(command, new CompletableFuture<>());
        boolean[] created = {false};
        boxes.compute(key, (k, box) -> {
            if (box == null) {
                box = new ArrayDeque<>();
                created[0] = true;                       // a mailbox exists exactly as long as it has a worker
            } else if (box.size() >= capacity) {
                item.reply.completeExceptionally(new FullException());
                return box;
            }
            box.add(item);
            return box;
        });
        if (created[0]) {
            try {
                workers.execute(() -> drain(key));
            } catch (RuntimeException shuttingDown) {
                var stranded = boxes.remove(key);
                if (stranded != null) stranded.forEach(i -> i.reply.completeExceptionally(shuttingDown));
            }
        }
        return item.reply;
    }

    private void drain(K key) {
        while (true) {
            var batch = new ArrayList<Item<C, R>>();
            boxes.compute(key, (k, box) -> {
                if (box == null) return null;
                while (batch.size() < maxBatch && !box.isEmpty()) batch.add(box.poll());
                return batch.isEmpty() ? null : box;
            });
            if (batch.isEmpty()) return;
            try {
                List<R> replies = handler.apply(key, batch.stream().map(Item::command).toList());
                for (int i = 0; i < batch.size(); i++) batch.get(i).reply.complete(replies.get(i));
            } catch (Throwable t) {                      // the worker must live on, or this key would be stuck for ever
                batch.forEach(i -> i.reply.completeExceptionally(t));
            }
        }
    }

    public int waiting() { return boxes.values().stream().mapToInt(ArrayDeque::size).sum(); }

    public int activeKeys() { return boxes.size(); }
}
