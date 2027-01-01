package com.jkbootup.metrics.index;

import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.model.Matcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndexTest {

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3})
    void listOperationsAgreeWithSets(long seed) {
        Random r = new Random(seed);
        for (int i = 0; i < 500; i++) {
            TreeSet<Integer> a = random(r), b = random(r);
            TreeSet<Integer> and = new TreeSet<>(a), or = new TreeSet<>(a), not = new TreeSet<>(a);
            and.retainAll(b);
            or.addAll(b);
            not.removeAll(b);
            assertArrayEquals(array(and), Postings.intersect(array(a), array(b)));
            assertArrayEquals(array(or), Postings.union(array(a), array(b)));
            assertArrayEquals(array(not), Postings.subtract(array(a), array(b)));
        }
    }

    private static TreeSet<Integer> random(Random r) {
        TreeSet<Integer> s = new TreeSet<>();
        for (int i = r.nextInt(3) == 0 ? r.nextInt(500) : r.nextInt(8); i > 0; i--) s.add(r.nextInt(600));
        return s;
    }

    private static int[] array(TreeSet<Integer> s) {
        return s.stream().mapToInt(Integer::intValue).toArray();
    }

    @ParameterizedTest
    @ValueSource(longs = {11, 12, 13})
    void selectingAgreesWithLookingAtEverySeries(long seed) {
        Random r = new Random(seed);
        MemIndex index = new MemIndex();
        List<Labels> all = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            Labels l = Labels.of(Labels.NAME, "m" + r.nextInt(5), "job", "j" + r.nextInt(3), "env", r.nextBoolean() ? "" : "e" + r.nextInt(3));
            all.add(l);
            index.add(i, l);
        }
        String[] names = {Labels.NAME, "job", "env", "nowhere"}, values = {"m1", "j0", "e1", "", "m[12]", "j.*", "e1|e2", ".*", ".+", "zzz"};
        for (int q = 0; q < 1000; q++) {
            List<Matcher> m = new ArrayList<>();
            for (int k = 1 + r.nextInt(3); k > 0; k--) m.add(new Matcher(names[r.nextInt(4)], Matcher.Op.values()[r.nextInt(4)], values[r.nextInt(values.length)]));
            int[] expected = java.util.stream.IntStream.range(0, all.size()).filter(i -> m.stream().allMatch(x -> x.matches(all.get(i).get(x.name())))).toArray();
            assertArrayEquals(expected, index.select(m), m.toString());
        }
    }

    @Test
    void readersSeeAConsistentPrefixWhileSeriesAreAdded() throws Exception {
        MemIndex index = new MemIndex();
        Thread writer = Thread.ofPlatform().start(() -> {
            for (int i = 0; i < 200_000; i++) index.add(i, Labels.of("a", "b"));
        });
        int seen = 0;
        while (writer.isAlive()) {
            int[] ids = index.postings("a", "b");
            assertTrue(ids.length >= seen, "a list never shrinks");
            seen = ids.length;
            for (int i = 0; i < ids.length; i += 997) assertEquals(i, ids[i]);
        }
        writer.join();
        assertEquals(200_000, index.postings("a", "b").length);
    }

    @Test
    void anEmptyLabelIsNoLabel() {
        assertEquals(Labels.of("a", "1"), Labels.of("a", "1", "b", ""));
    }
}
