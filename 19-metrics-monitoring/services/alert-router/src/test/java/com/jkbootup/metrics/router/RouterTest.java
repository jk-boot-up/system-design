package com.jkbootup.metrics.router;

import com.jkbootup.metrics.router.Router.Incoming;
import com.jkbootup.metrics.router.Router.Notification;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RouterTest {
    private static final long S = 1000, FAR = 1_000_000 * S;
    static final Settings SETTINGS = new Settings("replica", List.of("alertname", "job"), 10 * S, 60 * S, 3600 * S, S, 30 * S,
            Map.of("page", "http://pager", "ticket", "http://tickets"), "ticket", List.of(new Settings.Route(Map.of("severity", "page"), "page")),
            List.of(new Settings.Inhibition(Map.of("alertname", "Down"), Map.of("severity", "ticket"), Set.of("job"))));

    private State state = new State();
    private Router router = new Router(SETTINGS, state);

    private static Incoming alert(String name, String replica, long endsAt, String... more) {
        Map<String, String> l = new HashMap<>(Map.of("alertname", name, "job", "shop", "replica", replica, "severity", "page"));
        for (int i = 0; i < more.length; i += 2) l.put(more[i], more[i + 1]);
        return new Incoming(l, Map.of(), 0, endsAt);
    }

    private List<Notification> send(long now) {
        List<Notification> n = router.due(now);
        n.forEach(x -> router.delivered(x, now));
        return n;
    }

    @Test
    void twoReplicasMakeOneMessage() {
        router.receive(List.of(alert("Down", "a", FAR)), 0);
        router.receive(List.of(alert("Down", "b", FAR)), S);
        assertTrue(send(9 * S).isEmpty(), "waits for company");
        List<Notification> n = send(10 * S);
        assertEquals(1, n.size());
        assertEquals(1, n.getFirst().firing().size());
        assertEquals("page", n.getFirst().receiver());
        assertFalse(n.getFirst().firing().getFirst().labels().containsKey("replica"));
        assertEquals(1, router.merged);
        assertTrue(send(1000 * S).isEmpty());
    }

    @Test
    void fortyMachinesMakeOneMessageWithFortyLines() {
        for (int i = 0; i < 40; i++) router.receive(List.of(alert("Down", "a", FAR, "instance", "m" + i)), i * 100);
        List<Notification> n = send(10 * S);
        assertEquals(1, n.size());
        assertEquals(40, n.getFirst().firing().size());
    }

    @Test
    void anAlertEndsOnlyWhenEveryReplicaSaysSo() {
        router.receive(List.of(alert("Down", "a", FAR), alert("Down", "b", FAR)), 0);
        send(10 * S);
        router.receive(List.of(alert("Down", "a", 100 * S)), 100 * S);
        assertTrue(send(101 * S).isEmpty(), "b still sees it");
        router.receive(List.of(alert("Down", "b", 105 * S)), 105 * S);
        List<Notification> n = send(106 * S);
        assertEquals("resolved", n.getFirst().status());
        assertEquals(1, n.getFirst().resolved().size());
        send(107 * S);
        assertTrue(state.groups.isEmpty() && state.alerts.isEmpty(), "nothing is kept for ever");
    }

    @Test
    void whenTheSenderDiesItsAlertsRunOut() {
        router.receive(List.of(alert("Down", "a", 240 * S)), 0);
        send(10 * S);
        assertTrue(send(239 * S).isEmpty());
        assertEquals("resolved", send(240 * S).getFirst().status());
    }

    @Test
    void newMembersWaitForTheIntervalAndOldNewsIsRepeatedRarely() {
        router.receive(List.of(alert("Down", "a", FAR, "instance", "m1")), 0);
        send(10 * S);
        router.receive(List.of(alert("Down", "a", FAR, "instance", "m2")), 20 * S);
        assertTrue(send(69 * S).isEmpty());
        assertEquals(2, send(70 * S).getFirst().firing().size());
        assertTrue(send(70 * S + 3599 * S).isEmpty());
        assertEquals(1, send(70 * S + 3600 * S).size());
    }

    @Test
    void anAlertThatIsOverBeforeAnybodyWasToldIsForgotten() {
        router.receive(List.of(alert("Down", "a", 5 * S)), 0);
        assertTrue(send(10 * S).isEmpty());
        assertTrue(state.groups.isEmpty());
    }

    @Test
    void aFailedDeliveryIsRepeatedWithTheSameKeyAndLongerPauses() {
        router.receive(List.of(alert("Down", "a", FAR)), 0);
        Notification one = router.due(10 * S).getFirst();
        assertTrue(router.due(10 * S).isEmpty(), "not handed out twice while it is on its way");
        router.failed(one, 10 * S);
        assertTrue(router.due(10 * S + 999).isEmpty());
        Notification two = router.due(11 * S).getFirst();
        assertEquals(one.key(), two.key());
        router.failed(two, 11 * S);
        assertTrue(router.due(12 * S).isEmpty());
        Notification three = router.due(13 * S).getFirst();
        router.failed(three, 13 * S);
        router.receive(List.of(alert("Down", "a", FAR, "instance", "m2")), 14 * S);
        Notification four = router.due(17 * S).getFirst();
        assertNotEquals(one.key(), four.key(), "it says something else now");
    }

    @Test
    void aSilenceKeepsQuietUntilItEnds() {
        router.silence(new State.Silence("s1", Map.of("alertname", "Down"), 500 * S, "jo", "planned work"));
        router.receive(List.of(alert("Down", "a", FAR)), 0);
        assertTrue(send(10 * S).isEmpty());
        assertTrue(send(499 * S).isEmpty());
        assertEquals(1, send(500 * S).size());
        assertFalse(router.unsilence("s1"), "gone by itself");
    }

    @Test
    void theCauseSilencesItsSymptoms() {
        router.receive(List.of(alert("Down", "a", FAR), alert("Slow", "a", FAR, "severity", "ticket"), alert("Slow", "a", FAR, "severity", "ticket", "job", "other")), 0);
        List<Notification> n = send(10 * S);
        assertEquals(2, n.size());
        assertEquals(List.of("other", "shop"), n.stream().map(x -> x.groupLabels().get("job")).sorted().toList());
        assertTrue(n.stream().noneMatch(x -> x.groupLabels().equals(Map.of("alertname", "Slow", "job", "shop"))));
    }

    @Test
    void aRestartNeitherForgetsNorRepeats() throws Exception {
        router.receive(List.of(alert("Down", "a", FAR)), 0);
        send(10 * S);
        State copy = StateFile.JSON.readValue(StateFile.JSON.writeValueAsBytes(state), State.class);
        router = new Router(SETTINGS, copy);
        assertTrue(send(20 * S).isEmpty());
        router.receive(List.of(alert("Down", "a", 25 * S)), 25 * S);
        assertEquals("resolved", send(80 * S).getFirst().status());
    }

    @Test
    void aCrashAfterDeliveryRepeatsTheMessageUnderTheSameKey() throws Exception {
        router.receive(List.of(alert("Down", "a", FAR)), 0);
        byte[] saved = StateFile.JSON.writeValueAsBytes(state);
        String key = send(10 * S).getFirst().key();
        router = new Router(SETTINGS, StateFile.JSON.readValue(saved, State.class));
        assertEquals(key, send(11 * S).getFirst().key());
    }

    @Test
    void anUnknownReceiverStopsTheStart() {
        assertThrows(IllegalArgumentException.class, () -> new Settings("replica", List.of(), 0, 0, 0, 0, 0, Map.of("a", "http://a"), "b", List.of(), List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new Settings("replica", List.of(), 0, 0, 0, 0, 0, Map.of("a", "http://a"), "a", List.of(new Settings.Route(Map.of(), "x")), List.of()));
    }

    @Test
    void groupsAreIndependent() {
        List<String> receivers = new ArrayList<>();
        router.receive(List.of(alert("Down", "a", FAR), alert("Full", "a", FAR, "severity", "ticket", "job", "db")), 0);
        send(10 * S).forEach(n -> receivers.add(n.receiver()));
        assertEquals(List.of("page", "ticket"), receivers.stream().sorted().toList());
    }
}
