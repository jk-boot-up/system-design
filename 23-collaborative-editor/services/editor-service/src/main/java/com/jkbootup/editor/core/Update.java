package com.jkbootup.editor.core;

import java.util.ArrayList;
import java.util.List;

/** Consecutive operations of one site: the unit that is sent, stored and given a sequence number. */
public record Update(int site, List<Op> ops) {

    public Update {
        ops = List.copyOf(ops);
        if (ops.isEmpty()) throw new IllegalArgumentException("an update holds at least one operation");
        for (int i = 1; i < ops.size(); i++) {
            if (ops.get(i).counter() != ops.get(i - 1).next()) throw new IllegalArgumentException("operations of an update are consecutive");
        }
    }

    public static Update of(int site, Op... ops) {
        return new Update(site, List.of(ops));
    }

    public int from() {
        return ops.getFirst().counter();
    }

    public int next() {
        return ops.getLast().next();
    }

    /**
     * The part of this update that starts at {@code counter}. A client that lost the acknowledgement sends the same operations again, perhaps with
     * more text typed on the end; only what is new may be applied. A cut inside typed text leaves text that hangs on its own previous character.
     */
    public Update startingAt(int counter) {
        if (counter <= from()) return this;
        if (counter >= next()) throw new IllegalArgumentException("nothing is left");
        List<Op> rest = new ArrayList<>();
        for (Op op : ops) {
            if (op.next() <= counter) continue;
            if (op.counter() < counter && op instanceof Op.Insert in) {
                rest.add(new Op.Insert(counter, new Id(site, counter - 1), Side.RIGHT, in.text().substring(counter - in.counter())));
            } else {
                rest.add(op);
            }
        }
        return new Update(site, rest);
    }
}
