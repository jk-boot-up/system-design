package com.jkbootup.leaderboard.core;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * A sorted list that also knows positions: insert, remove, "how many are ahead of X" and "who is at place N" all take about log n steps.
 *
 * <p>A plain linked list is sorted but slow to walk. A skip list adds express lanes: each node is given a random height, and a node of height h stands in
 * the lowest h lanes. A search rides the highest lane until the next stop would be too far, then goes one lane down. A balanced tree does the
 * same job; the skip list needs no rotations, and walking to the next neighbour is one pointer, which is what a board does all day.
 *
 * <p>The part that makes it a leaderboard is {@code span}: every link remembers how many places it jumps. Adding up the spans on the way to a node
 * gives its position, without visiting the nodes in between. Redis sorted sets work on the same idea.
 *
 * <p>Not thread-safe: the owner holds a lock (see {@code SkipListShardStore}).
 */
public final class RankedSkipList {
    /** One node in four climbs a lane higher: 1.33 links per node on average instead of 2, for slightly longer walks. */
    private static final int CLIMB_ONE_IN = 4;
    /** 4^16 is more than four billion entries. */
    static final int MAX_LANES = 16;

    private static final class Node {
        final Standing value;
        final Node[] next;
        /** span[i]: places from this node to next[i]; when there is no next, the number of nodes behind this one. */
        final int[] span;

        Node(Standing value, int height) {
            this.value = value;
            next = new Node[height];
            span = new int[height];
        }
    }

    private final Node head = new Node(null, MAX_LANES);
    private final RandomGenerator random;
    private final Node[] before = new Node[MAX_LANES];     // reused by every write: the last node ahead of the target, per lane
    private final int[] passed = new int[MAX_LANES];       // and how many places were passed to get there
    private int lanes = 1;
    private int size;

    public RankedSkipList(RandomGenerator random) { this.random = random; }

    public int size() { return size; }

    /** @return false when exactly this entry is already in the list */
    public boolean insert(Standing s) {
        walkTo(s);
        Node after = before[0].next[0];
        if (after != null && after.value.equals(s)) return false;

        int height = randomHeight();
        for (; lanes < height; lanes++) {                  // a new lane begins at the head and jumps over everybody
            before[lanes] = head;
            passed[lanes] = 0;
            head.span[lanes] = size;
        }
        Node node = new Node(s, height);
        for (int i = 0; i < height; i++) {
            int between = passed[0] - passed[i];           // nodes between before[i] and the new node
            node.next[i] = before[i].next[i];
            node.span[i] = before[i].span[i] - between;
            before[i].next[i] = node;
            before[i].span[i] = between + 1;
        }
        for (int i = height; i < lanes; i++) before[i].span[i]++;      // lanes above only jump one place further
        size++;
        return true;
    }

    /** @return false when the entry is not in the list */
    public boolean remove(Standing s) {
        walkTo(s);
        Node node = before[0].next[0];
        if (node == null || !node.value.equals(s)) return false;
        for (int i = 0; i < lanes; i++) {
            if (i < node.next.length) {
                before[i].next[i] = node.next[i];
                before[i].span[i] += node.span[i] - 1;
            } else {
                before[i].span[i]--;
            }
        }
        while (lanes > 1 && head.next[lanes - 1] == null) lanes--;
        size--;
        return true;
    }

    /** How many entries stand ahead of this one. The entry itself does not have to be in the list, which is what lets shards be added up. */
    public int countAhead(Standing s) {
        Node x = head;
        int position = 0;
        for (int i = lanes - 1; i >= 0; i--) {
            while (x.next[i] != null && x.next[i].value.compareTo(s) < 0) {
                position += x.span[i];
                x = x.next[i];
            }
        }
        return position;
    }

    /** The entries from place {@code from} (0 is the best) on, at most {@code count}. */
    public List<Standing> range(int from, int count) {
        List<Standing> out = new ArrayList<>(Math.max(0, Math.min(count, size - from)));
        if (from < 0 || from >= size || count <= 0) return out;
        Node x = head;
        int position = 0, target = from + 1;               // the head is place 0 of the walk
        for (int i = lanes - 1; i >= 0; i--) {
            while (x.next[i] != null && position + x.span[i] <= target) {
                position += x.span[i];
                x = x.next[i];
            }
        }
        for (; x != null && out.size() < count; x = x.next[0]) out.add(x.value);
        return out;
    }

    private void walkTo(Standing s) {
        Node x = head;
        int position = 0;
        for (int i = lanes - 1; i >= 0; i--) {
            while (x.next[i] != null && x.next[i].value.compareTo(s) < 0) {
                position += x.span[i];
                x = x.next[i];
            }
            before[i] = x;
            passed[i] = position;
        }
    }

    private int randomHeight() {
        int h = 1;
        while (h < MAX_LANES && random.nextInt(CLIMB_ONE_IN) == 0) h++;
        return h;
    }

    /** Walks every lane and checks order and spans. For tests: it visits everything. */
    void verify() {
        List<Node> all = new ArrayList<>();
        Map<Node, Integer> placeOf = new IdentityHashMap<>();
        for (Node x = head.next[0]; x != null; x = x.next[0]) {
            all.add(x);
            placeOf.put(x, all.size());
        }
        if (all.size() != size) throw new IllegalStateException("size " + size + " but " + all.size() + " nodes");
        for (int i = 1; i < all.size(); i++)
            if (all.get(i - 1).value.compareTo(all.get(i).value) >= 0) throw new IllegalStateException("order broken at " + i);
        for (int lane = 0; lane < lanes; lane++) {
            int position = 0;
            for (Node x = head; x != null; x = x.next[lane]) {
                Node next = x.next[lane];
                int expected = next == null ? size - position : placeOf.get(next) - position;
                if (x.span[lane] != expected) throw new IllegalStateException("span " + x.span[lane] + " instead of " + expected + " in lane " + lane);
                position += x.span[lane];
            }
        }
    }

    /** The lanes from top to bottom, as the walkthrough draws them. */
    public List<String> lanes() {
        List<String> out = new ArrayList<>();
        for (int i = lanes - 1; i >= 0; i--) {
            StringBuilder b = new StringBuilder("head");
            for (Node x = head; x.next[i] != null; x = x.next[i]) b.append(" -").append(x.span[i]).append("-> ").append(x.next[i].value.player());
            out.add(b.toString());
        }
        return out;
    }
}
