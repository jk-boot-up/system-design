package com.jkbootup.editor.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * A text that merges by itself: a sequence CRDT (conflict-free replicated data type) in the manner of Fugue.
 *
 * <p>The characters form a tree. Reading a node means: its left children, the node itself, its right children; siblings in the order of their
 * names. A new character between {@code a} and {@code b} becomes the right child of {@code a} if {@code a} has none, and otherwise the left child
 * of {@code b}. Because the tree is a plain set of (name, parent, side) facts that are only ever added, replicas that hold the same facts read the
 * same text, whatever the order in which the facts arrived. And because a word typed forwards is one chain to the right, and a word typed
 * backwards one chain to the left, two words typed at the same place at the same time end up one after the other instead of letter by letter
 * mixed.
 *
 * <p>Not safe for use by several threads: one document has one owner thread.
 */
public final class SequenceDoc {
    private final BlockTree order = new BlockTree(0x5EED);
    private final Map<Integer, TreeMap<Integer, Block>> bySite = new HashMap<>();
    private final Block root;
    private int deletedChars;

    public SequenceDoc() {
        root = new Block(Id.ROOT.site(), Id.ROOT.counter(), 1, null, Side.RIGHT, null);
        order.addFirst(root);
        index(root);
    }

    /** Rebuilds a document from its blocks in document order. No merging is needed: the order is already known. */
    public static SequenceDoc fromBlocks(Iterable<BlockRecord> records) {
        SequenceDoc doc = new SequenceDoc();
        List<Block> blocks = new ArrayList<>();
        Block last = doc.root;
        for (BlockRecord r : records) {
            Block b = new Block(r.site(), r.start(), r.length(), r.parent(), r.side(), r.text() == null ? null : new StringBuilder(r.text()));
            doc.order.insertAfter(last, b);
            doc.index(b);
            if (b.deleted()) doc.deletedChars += b.length;
            blocks.add(b);
            last = b;
        }
        for (Block b : blocks) {        // a left child stands before its parent, so the links need a pass of their own
            Block p = doc.blockOf(b.parent);
            Id end = b.side == Side.LEFT ? p.firstId() : p.lastId();
            if (!end.equals(b.parent)) throw new IllegalArgumentException("block " + b.firstId() + " hangs on the middle of another block");
            p.addChild(b);
        }
        return doc;
    }

    // ---------- reading ----------

    public int length() {
        return order.visible();
    }

    public String text() {
        StringBuilder out = new StringBuilder(length());
        for (Block b = order.first(); b != null; b = order.next(b)) if (!b.deleted()) out.append(b.text);
        return out.toString();
    }

    public int blockCount() {
        return order.size() - 1;
    }

    /** Characters that are deleted but still hold a place. */
    public int tombstones() {
        return deletedChars;
    }

    public void forEachBlock(Consumer<BlockRecord> visit) {
        for (Block b = order.next(root); b != null; b = order.next(b)) {
            visit.accept(new BlockRecord(b.site, b.start, b.length, b.parent, b.side, b.deleted() ? null : b.text.toString()));
        }
    }

    /** The name of the visible character at an index. */
    public Id idAt(int index) {
        Block b = order.find(index);
        return new Id(b.site, b.start + index - order.visibleBefore(b));
    }

    /** The index just after this character, or where it used to be if it is deleted. This is how a cursor stays with its text. */
    public int indexAfter(Id id) {
        Block b = blockOf(id);
        return order.visibleBefore(b) + (b.deleted() ? 0 : id.counter() - b.start + 1);
    }

    public boolean isVisible(Id id) {
        Block b = lookup(id.site(), id.counter());
        return b != null && !b.deleted();
    }

    public boolean contains(Id id) {
        return lookup(id.site(), id.counter()) != null;
    }

    /** How many characters of this site from {@code counter} on are known without a gap; 0 if that one is not. */
    public int knownFrom(int site, int counter) {
        Block b = lookup(site, counter);
        return b == null ? 0 : b.end() - counter;
    }

    // ---------- local edits: positions become names here, once, where the position is still true ----------

    public Op.Insert insert(int site, int counter, int index, String text) {
        if (text.isEmpty()) throw new IllegalArgumentException("nothing to insert");
        if (index < 0 || index > length()) throw new IndexOutOfBoundsException("index " + index + " of " + length());
        return insertAfterId(site, counter, index == 0 ? Id.ROOT : idAt(index - 1), text);
    }

    /** Inserts directly after a character, which may be a deleted one. */
    public Op.Insert insertAfterId(int site, int counter, Id left, String text) {
        Block b = blockOf(left);
        Op.Insert op;
        if (left.counter() < b.end() - 1) {
            op = new Op.Insert(counter, new Id(b.site, left.counter() + 1), Side.LEFT, text);
        } else if (b.rightChildren.isEmpty()) {
            op = new Op.Insert(counter, left, Side.RIGHT, text);
        } else {
            op = new Op.Insert(counter, order.next(b).firstId(), Side.LEFT, text);
        }
        apply(site, op);
        return op;
    }

    public Op.Delete delete(int site, int counter, int index, int count) {
        Op.Delete op = new Op.Delete(counter, rangesAt(index, count));
        apply(site, op);
        return op;
    }

    /** The names of {@code count} visible characters from {@code index} on. */
    public List<Op.Range> rangesAt(int index, int count) {
        if (count <= 0 || index < 0 || index + count > length()) {
            throw new IndexOutOfBoundsException(count + " characters at " + index + " of " + length());
        }
        List<Op.Range> ranges = new ArrayList<>();
        Block b = order.find(index);
        int offset = index - order.visibleBefore(b);
        for (int rest = count; rest > 0; b = order.next(b), offset = 0) {
            if (b.deleted()) continue;
            int n = Math.min(rest, b.length - offset);
            addRange(ranges, new Op.Range(b.site, b.start + offset, n));
            rest -= n;
        }
        return ranges;
    }

    /** The visible text of a range of names, without what is deleted. */
    public String visibleText(Op.Range range) {
        StringBuilder out = new StringBuilder();
        for (int at = range.start(); at < range.end(); ) {
            Block b = blockOf(new Id(range.site(), at));
            int end = Math.min(range.end(), b.end());
            if (!b.deleted()) out.append(b.text, at - b.start, end - b.start);
            at = end;
        }
        return out.toString();
    }

    private static void addRange(List<Op.Range> ranges, Op.Range r) {
        if (!ranges.isEmpty()) {
            Op.Range last = ranges.getLast();
            if (last.site() == r.site() && last.end() == r.start()) {
                ranges.set(ranges.size() - 1, new Op.Range(r.site(), last.start(), last.length() + r.length()));
                return;
            }
        }
        ranges.add(r);
    }

    // ---------- applying operations, local and remote alike ----------

    public List<Change> apply(int site, Op op) {
        return switch (op) {
            case Op.Insert in -> List.of(integrate(site, in));
            case Op.Delete del -> erase(del);
        };
    }

    private Change integrate(int site, Op.Insert in) {
        Block p = blockOf(in.parent());
        // the common case by far: the next letter of a word that is being typed
        if (in.side() == Side.RIGHT && p.site == site && p.end() == in.counter() && in.parent().counter() == p.end() - 1
                && p.rightChildren.isEmpty() && !p.deleted()) {
            int at = order.visibleBefore(p) + p.length;
            p.text.append(in.text());
            p.length += in.text().length();
            order.changed(p);
            return new Change(at, 0, in.text());
        }
        // children hang on the ends of a block only
        if (in.side() == Side.RIGHT) split(p, in.parent().counter() + 1);
        else p = split(p, in.parent().counter());

        Block b = new Block(site, in.counter(), in.text().length(), in.parent(), in.side(), new StringBuilder(in.text()));
        int place = p.addChild(b);
        List<Block> siblings = in.side() == Side.LEFT ? p.leftChildren : p.rightChildren;
        if (place + 1 < siblings.size()) order.insertBefore(firstOf(siblings.get(place + 1)), b);
        else if (in.side() == Side.LEFT) order.insertBefore(p, b);
        else order.insertAfter(place == 0 ? p : lastOf(siblings.get(place - 1)), b);
        index(b);
        return new Change(order.visibleBefore(b), 0, in.text());
    }

    private List<Change> erase(Op.Delete del) {
        List<Change> changes = new ArrayList<>();
        for (Op.Range r : del.ranges()) {
            for (int at = r.start(); at < r.end(); ) {
                Block b = blockOf(new Id(r.site(), at));
                int end = Math.min(r.end(), b.end());
                if (!b.deleted()) {
                    b = split(b, at);
                    split(b, end);
                    changes.add(new Change(order.visibleBefore(b), b.length, ""));
                    b.text = null;
                    deletedChars += b.length;
                    order.changed(b);
                    joinTombstones(b);
                }
                at = end;
            }
        }
        return changes;
    }

    /** Cuts a block before {@code counter} and returns the part that starts there; the block itself if the cut is at its start. */
    private Block split(Block b, int counter) {
        if (counter <= b.start) return b;
        if (counter >= b.end()) return b;
        int head = counter - b.start;
        StringBuilder tailText = b.deleted() ? null : new StringBuilder(b.text.substring(head));
        Block tail = new Block(b.site, counter, b.length - head, new Id(b.site, counter - 1), Side.RIGHT, tailText);
        tail.rightChildren = b.rightChildren;
        b.rightChildren = new ArrayList<>(List.of(tail));
        b.length = head;
        if (!b.deleted()) b.text.setLength(head);
        order.changed(b);
        order.insertAfter(b, tail);
        index(tail);
        return tail;
    }

    /** Neighbouring tombstones that were typed as one run become one block again, so deleting a page leaves one record and not a thousand. */
    private void joinTombstones(Block b) {
        if (b.rightChildren.size() == 1) join(b, b.rightChildren.getFirst());
        Block before = b.side == Side.RIGHT && b.parent.site() == b.site && b.parent.counter() == b.start - 1 ? lookup(b.site, b.start - 1) : null;
        if (before != null) join(before, b);
    }

    private void join(Block a, Block b) {
        boolean oneRun = a.deleted() && b.deleted() && a.site == b.site && a.end() == b.start && a != root
                && a.rightChildren.size() == 1 && a.rightChildren.getFirst() == b && b.leftChildren.isEmpty();
        if (!oneRun) return;
        order.remove(b);
        bySite.get(b.site).remove(b.start);
        a.length += b.length;
        a.rightChildren = b.rightChildren;
    }

    private static Block firstOf(Block b) {
        while (!b.leftChildren.isEmpty()) b = b.leftChildren.getFirst();
        return b;
    }

    private static Block lastOf(Block b) {
        while (!b.rightChildren.isEmpty()) b = b.rightChildren.getLast();
        return b;
    }

    private void index(Block b) {
        bySite.computeIfAbsent(b.site, s -> new TreeMap<>()).put(b.start, b);
    }

    private Block lookup(int site, int counter) {
        TreeMap<Integer, Block> blocks = bySite.get(site);
        var e = blocks == null ? null : blocks.floorEntry(counter);
        return e == null || counter >= e.getValue().end() ? null : e.getValue();
    }

    private Block blockOf(Id id) {
        Block b = lookup(id.site(), id.counter());
        if (b == null) throw new MissingDependencyException("character " + id + " is not known here");
        return b;
    }
}
