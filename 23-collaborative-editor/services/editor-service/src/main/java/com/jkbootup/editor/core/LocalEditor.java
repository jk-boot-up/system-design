package com.jkbootup.editor.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * One person's side of a document: turns typing into updates, and undoes that person's own edits only. The browser editor does the same in
 * JavaScript; this one serves the tests, the simulator and the demo.
 *
 * <p>Undo never rewinds history, because others have built on it. Undoing typed text deletes it. Undoing a deletion types the text again next to the
 * tombstone, under new names; {@code replacedBy} remembers old name → new name, so that a still older entry of the history finds the text again.
 */
public final class LocalEditor {
    private static final long TYPING_PAUSE_MS = 800;

    private sealed interface Entry {
        record Added(List<Op.Range> ranges) implements Entry { }

        record Removed(List<Piece> pieces) implements Entry { }
    }

    private record Piece(Op.Range range, String text) { }

    private final Replica replica;
    private final int site;
    private final LongSupplier clock;
    private final Deque<Entry> undo = new ArrayDeque<>();
    private final Deque<Entry> redo = new ArrayDeque<>();
    private final Map<Id, Id> replacedBy = new HashMap<>();
    private long lastTyped = Long.MIN_VALUE / 2;
    private int lastTypedEnd = -1;

    public LocalEditor(Replica replica, int site, LongSupplier clock) {
        this.replica = replica;
        this.site = site;
        this.clock = clock;
    }

    public Replica replica() {
        return replica;
    }

    public int site() {
        return site;
    }

    public String text() {
        return replica.text();
    }

    public Update type(int index, String text) {
        Op.Insert op = replica.doc().insert(site, counter(), index, text);
        long now = clock.getAsLong();
        Op.Range typed = new Op.Range(site, op.counter(), text.length());
        boolean sameWord = op.parent().equals(new Id(site, lastTypedEnd)) && op.side() == Side.RIGHT && now - lastTyped < TYPING_PAUSE_MS;
        if (sameWord && undo.peek() instanceof Entry.Added(var ranges)) {
            undo.pop();
            List<Op.Range> longer = new ArrayList<>(ranges);
            Op.Range last = longer.removeLast();
            if (last.end() == typed.start()) longer.add(new Op.Range(site, last.start(), last.length() + typed.length()));
            else { longer.add(last); longer.add(typed); }
            undo.push(new Entry.Added(longer));
        } else {
            undo.push(new Entry.Added(List.of(typed)));
        }
        lastTyped = now;
        lastTypedEnd = op.next() - 1;
        redo.clear();
        return done(op);
    }

    public Update erase(int index, int count) {
        List<Piece> pieces = pieces(replica.doc().rangesAt(index, count));
        Op.Delete op = replica.doc().delete(site, counter(), index, count);
        undo.push(new Entry.Removed(pieces));
        redo.clear();
        lastTypedEnd = -1;
        return done(op);
    }

    /** Null if there is nothing left to undo. */
    public Update undo() {
        return revert(undo, redo);
    }

    public Update redo() {
        return revert(redo, undo);
    }

    private Update revert(Deque<Entry> from, Deque<Entry> to) {
        lastTypedEnd = -1;
        while (!from.isEmpty()) {
            Update u = switch (from.pop()) {
                case Entry.Added(var ranges) -> removeAgain(ranges, to);
                case Entry.Removed(var pieces) -> typeAgain(pieces, to);
            };
            if (u != null) return u;        // null: others have deleted this text meanwhile, so go on to the entry before
        }
        return null;
    }

    private Update removeAgain(List<Op.Range> ranges, Deque<Entry> to) {
        List<Op.Range> visible = new ArrayList<>();
        for (Op.Range r : ranges) {
            for (int c = r.start(); c < r.end(); c++) {
                Id id = latest(new Id(r.site(), c));
                if (!replica.doc().isVisible(id)) continue;
                Op.Range last = visible.isEmpty() ? null : visible.getLast();
                if (last != null && last.site() == id.site() && last.end() == id.counter()) {
                    visible.set(visible.size() - 1, new Op.Range(last.site(), last.start(), last.length() + 1));
                } else {
                    visible.add(new Op.Range(id.site(), id.counter(), 1));
                }
            }
        }
        if (visible.isEmpty()) return null;
        List<Piece> pieces = pieces(visible);
        Op.Delete op = new Op.Delete(counter(), visible);
        replica.doc().apply(site, op);
        to.push(new Entry.Removed(pieces));
        return done(op);
    }

    private Update typeAgain(List<Piece> pieces, Deque<Entry> to) {
        List<Op> ops = new ArrayList<>();
        List<Op.Range> added = new ArrayList<>();
        int counter = counter();
        for (Piece p : pieces) {
            Op.Insert op = replica.doc().insertAfterId(site, counter, new Id(p.range().site(), p.range().end() - 1), p.text());
            for (int i = 0; i < p.range().length(); i++) {
                replacedBy.put(new Id(p.range().site(), p.range().start() + i), new Id(site, counter + i));
            }
            added.add(new Op.Range(site, counter, p.text().length()));
            ops.add(op);
            counter = op.next();
        }
        to.push(new Entry.Added(added));
        Update u = new Update(site, ops);
        replica.markApplied(u);
        return u;
    }

    private Id latest(Id id) {
        for (Id newer = replacedBy.get(id); newer != null; newer = replacedBy.get(id)) id = newer;
        return id;
    }

    private List<Piece> pieces(List<Op.Range> ranges) {
        return ranges.stream().map(r -> new Piece(r, replica.doc().visibleText(r))).toList();
    }

    private int counter() {
        return replica.next(site);
    }

    private Update done(Op op) {
        Update u = Update.of(site, op);
        replica.markApplied(u);
        return u;
    }
}
