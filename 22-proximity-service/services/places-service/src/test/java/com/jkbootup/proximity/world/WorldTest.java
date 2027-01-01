package com.jkbootup.proximity.world;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.proximity.geo.CellIndex;
import com.jkbootup.proximity.geo.Point;
import com.jkbootup.proximity.geo.Query;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class WorldTest {
    private static List<World.Seed> make(long seed) { List<World.Seed> out = new ArrayList<>(); World.generate(20_000, seed, out::add); return out; }

    @Test
    void theSameSeedGivesTheSameWorld() {
        assertThat(make(1)).isEqualTo(make(1));
        assertThat(make(1)).isNotEqualTo(make(2));
    }

    @Test
    void theCityIsDenseAndTheDesertIsEmpty() {
        CellIndex index = new CellIndex();
        for (World.Seed s : make(22)) index.put(Point.of(index.size() + 1, s.lat(), s.lng()));
        var city = World.VELMORA.centre();
        var desert = World.SAHL_EMPTY.centre();
        assertThat(index.within(Query.of(city.lat(), city.lng(), 2_000)).matched()).isGreaterThan(800);
        assertThat(index.within(Query.of(desert.lat(), desert.lng(), 2_000)).matched()).isLessThan(3);
    }
}
