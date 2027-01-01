package com.jkbootup.proximity.friends.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.proximity.friends.core.Geo.Spot;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ViewerTest {
    private static final double DEGREE = 111_195;

    private final Viewer viewer = new Viewer(5_000, 5_500);

    private static Position at(String user, double metresNorth, long at) { return new Position(user, new Spot(metresNorth / DEGREE, 0), at, false); }

    private Viewer watching(String... friends) { viewer.friends(List.of(friends)); viewer.moved(new Spot(0, 0)); return viewer; }

    @Test
    void aFriendAppearsInsideTheCircleAndDisappearsOutside() {
        watching("mara");
        assertThat(viewer.friendMoved(at("mara", 6_000, 1))).isEmpty();
        assertThat(viewer.friendMoved(at("mara", 4_900, 2))).get().matches(Viewer.Sight::near);
        assertThat(viewer.friendMoved(at("mara", 5_600, 3))).get().matches(s -> !s.near());
        assertThat(viewer.friendMoved(at("mara", 7_000, 4))).isEmpty();
    }

    @Test
    void walkingAlongTheBorderDoesNotBlink() {
        watching("mara");
        int changes = 0;
        boolean near = false;
        for (int i = 0; i < 100; i++) {
            var s = viewer.friendMoved(at("mara", i % 2 == 0 ? 4_950 : 5_050, i + 1));
            if (s.isPresent() && s.get().near() != near) { changes++; near = !near; }
        }
        assertThat(changes).isEqualTo(1);
    }

    @Test
    void oldAndRepeatedPositionsAreIgnored() {
        watching("mara");
        viewer.friendMoved(at("mara", 100, 10));
        assertThat(viewer.friendMoved(at("mara", 9_000, 9))).isEmpty();
        assertThat(viewer.friendMoved(at("mara", 100, 10))).isEmpty();
        assertThat(viewer.near()).containsExactly("mara");
    }

    @Test
    void nothingIsSeenBeforeTheViewerHasAPositionThenEverythingAtOnce() {
        viewer.friends(List.of("mara", "ilo", "far"));
        assertThat(viewer.friendMoved(at("mara", 100, 1))).isEmpty();
        viewer.friendMoved(at("ilo", 200, 1));
        viewer.friendMoved(at("far", 90_000, 1));
        assertThat(viewer.moved(new Spot(0, 0))).extracting(Viewer.Sight::friend).containsExactlyInAnyOrder("mara", "ilo");
    }

    @Test
    void theOwnMovementTellsOnlyWhoEntersOrLeaves() {
        watching("mara", "ilo");
        viewer.friendMoved(at("mara", 100, 1));
        viewer.friendMoved(at("ilo", 9_000, 1));
        assertThat(viewer.moved(new Spot(10 / DEGREE, 0))).isEmpty();
        assertThat(viewer.moved(new Spot(8_000 / DEGREE, 0))).extracting(Viewer.Sight::friend, Viewer.Sight::near)
            .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("mara", false), org.assertj.core.groups.Tuple.tuple("ilo", true));
    }

    @Test
    void anEndedFriendshipDisappearsAtOnceAndLateMessagesChangeNothing() {
        watching("mara");
        viewer.friendMoved(at("mara", 100, 1));
        assertThat(viewer.friends(Set.of())).singleElement().matches(s -> !s.near());
        assertThat(viewer.friendMoved(at("mara", 100, 2))).isEmpty();
        assertThat(viewer.near()).isEmpty();
    }

    @Test
    void theNewsThatAFriendIsSilentDoesNotRemoveANewerPosition() {
        watching("mara");
        viewer.friendMoved(at("mara", 100, 50));
        assertThat(viewer.friendGone("mara", 40)).isEmpty();
        assertThat(viewer.near()).containsExactly("mara");
        assertThat(viewer.friendGone("mara", 50)).isPresent();
        assertThat(viewer.friendGone("mara", 99)).isEmpty();
    }

    @Test
    void applyingOnlyTheNewestSightOfEachFriendGivesTheSamePictureAsApplyingAll() {
        // This is the property that allows the outbox to skip messages.
        watching("a", "b", "c");
        Random r = new Random(5);
        java.util.Map<String, Boolean> last = new java.util.HashMap<>();
        for (int i = 1; i <= 5_000; i++) {
            if (r.nextInt(4) == 0) viewer.moved(new Spot(r.nextInt(12_000) / DEGREE, 0)).forEach(s -> last.put(s.friend(), s.near()));
            else viewer.friendMoved(at(List.of("a", "b", "c").get(r.nextInt(3)), r.nextInt(12_000), i)).ifPresent(s -> last.put(s.friend(), s.near()));
            assertThat(viewer.near()).isEqualTo(last.entrySet().stream().filter(java.util.Map.Entry::getValue).map(java.util.Map.Entry::getKey).collect(java.util.stream.Collectors.toSet()));
        }
    }
}
