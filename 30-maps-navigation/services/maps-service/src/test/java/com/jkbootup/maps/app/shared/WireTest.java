package com.jkbootup.maps.app.shared;

import com.jkbootup.maps.core.match.HmmMatcher;
import com.jkbootup.maps.core.match.Observation;
import com.jkbootup.maps.core.traffic.RegionSpeeds;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WireTest {
    @Test
    void messages_come_back_as_they_were() {
        Wire.Positions p = new Wire.Positions(-5L, List.of(new HmmMatcher.Point(1.5, -2.25, 1_767_600_000_000L), new HmmMatcher.Point(3, 4, 7)));
        assertThat(Wire.positions(Wire.positions(p))).isEqualTo(p);
        List<Observation> o = List.of(new Observation(9, 123_456, 1_767_600_000_000L, 12.5, 900), new Observation(10, 0, 1, 0, 1));
        assertThat(Wire.observations(Wire.observations("a-map", o))).isEqualTo(new Wire.Observed("a-map".hashCode(), o));
        RegionSpeeds s = new RegionSpeeds(7, "a-map", 99, new int[] {3, 70_000}, new byte[] {1, 90}, new byte[] {2, 127});
        RegionSpeeds back = Wire.speeds(Wire.speeds(s));
        assertThat(back.edges()).isEqualTo(s.edges());
        assertThat(back.kmh()).isEqualTo(s.kmh());
        assertThat(back.vehicles()).isEqualTo(s.vehicles());
        assertThat(back.edition()).isEqualTo("a-map");
        assertThat(back.region()).isEqualTo(7);
    }

    @Test
    void a_position_takes_sixteen_bytes() {
        HmmMatcher.Point p = new HmmMatcher.Point(1, 2, 3);
        assertThat(Wire.positions(new Wire.Positions(1, List.of(p, p, p))).length - Wire.positions(new Wire.Positions(1, List.of(p, p))).length).isEqualTo(16);
    }

    @Test
    void damaged_and_unknown_messages_are_refused() {
        byte[] good = Wire.speeds(new RegionSpeeds(1, "m", 1, new int[] {1}, new byte[1], new byte[1]));
        assertThatThrownBy(() -> Wire.speeds(Arrays.copyOf(good, good.length - 1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Wire.positions(new byte[] {42, 0, 0})).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Wire.observations(new byte[0])).isInstanceOf(IllegalArgumentException.class);
    }
}
