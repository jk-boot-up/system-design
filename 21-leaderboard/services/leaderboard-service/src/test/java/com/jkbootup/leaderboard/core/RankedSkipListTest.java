package com.jkbootup.leaderboard.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RankedSkipListTest {
    private static RankedSkipList list(long seed) { return new RankedSkipList(new SplittableRandom(seed)); }

    @Test
    void anEmptyListAnswersEverythingWithNothing() {
        RankedSkipList l = list(1);
        assertThat(l.size()).isZero();
        assertThat(l.countAhead(new Standing("ada", 5))).isZero();
        assertThat(l.range(0, 10)).isEmpty();
        assertThat(l.remove(new Standing("ada", 5))).isFalse();
        l.verify();
    }

    @Test
    void theSameEntryIsNotTakenTwice() {
        RankedSkipList l = list(1);
        assertThat(l.insert(new Standing("ada", 5))).isTrue();
        assertThat(l.insert(new Standing("ada", 5))).isFalse();
        assertThat(l.size()).isEqualTo(1);
    }

    @Test
    void equalKeysAreOrderedByIdLargerFirstAsRedisDoes() {
        RankedSkipList l = list(1);
        for (String p : List.of("bo", "ada", "Zed", "cy")) l.insert(new Standing(p, 5));
        assertThat(l.range(0, 4)).extracting(Standing::player).containsExactly("cy", "bo", "ada", "Zed");
    }

    @Test
    void aPointThatIsNotInTheListHasAPositionToo() {
        RankedSkipList l = list(1);
        for (int k = 10; k <= 100; k += 10) l.insert(new Standing("p" + k, k));
        assertThat(l.countAhead(new Standing("visitor", 55))).isEqualTo(5);
        assertThat(l.countAhead(new Standing("visitor", 1000))).isZero();
        assertThat(l.countAhead(new Standing("visitor", 0))).isEqualTo(10);
    }

    /** Thousands of random changes, compared after each with the simplest thing that can be right: a sorted set that is counted by walking. */
    @ParameterizedTest
    @ValueSource(longs = {11, 12, 13, 14, 15, 16})
    void behavesLikeASortedSetThatIsCountedByHand(long seed) {
        SplittableRandom random = new SplittableRandom(seed);
        RankedSkipList l = list(seed);
        TreeSet<Standing> model = new TreeSet<>();
        for (int i = 0; i < 3_000; i++) {
            Standing s = new Standing("p" + random.nextInt(60), random.nextInt(12));      // few values, so ties and repeats are common
            if (random.nextInt(5) < 3) assertThat(l.insert(s)).isEqualTo(model.add(s));
            else assertThat(l.remove(s)).isEqualTo(model.remove(s));
            Standing point = new Standing("p" + random.nextInt(60), random.nextInt(12));
            assertThat(l.countAhead(point)).isEqualTo(model.headSet(point).size());
            int from = random.nextInt(80), count = random.nextInt(10);
            assertThat(l.range(from, count)).isEqualTo(new ArrayList<>(model).stream().skip(from).limit(count).toList());
            if (i % 50 == 0) l.verify();
        }
        l.verify();
    }

    @Test
    void everyPlaceIsFoundAndEveryEntryKnowsItsPlace() {
        RankedSkipList l = list(3);
        SplittableRandom random = new SplittableRandom(3);
        for (int i = 0; i < 20_000; i++) l.insert(new Standing("p" + i, random.nextLong(1L << 53)));
        l.verify();
        for (int place = 0; place < 20_000; place += 37) assertThat(l.countAhead(l.range(place, 1).getFirst())).isEqualTo(place);
    }

    @Test
    void anEmptiedListIsAsGoodAsNew() {
        RankedSkipList l = list(4);
        for (int round = 0; round < 3; round++) {
            for (int i = 0; i < 500; i++) l.insert(new Standing("p" + i, i));
            for (int i = 0; i < 500; i++) assertThat(l.remove(new Standing("p" + i, i))).isTrue();
            assertThat(l.size()).isZero();
            assertThat(l.lanes()).hasSize(1);
            l.verify();
        }
    }
}
