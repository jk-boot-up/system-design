package com.jkbootup.metrics.router;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Turns many alerts into few messages. Pure logic: it is told the time and returns what is due; somebody else delivers it and reports
 * back. Callers take turns (all methods are synchronized); no method waits for anything.
 *
 * <p>Delivery is at least once. The receiver gets the same {@link Notification#key} for every attempt and can drop repeats.
 */
public final class Router {
    /** An alert as a metrics server sends it. */
    public record Incoming(Map<String, String> labels, Map<String, String> annotations, long startsAt, long endsAt) {
    }

    public record Line(Map<String, String> labels, Map<String, String> annotations, long startsAt) {
    }

    /** One message for one receiver. {@code group} is the internal name of the group, {@code key} identifies the message. */
    public record Notification(String key, String group, String receiver, String status, Map<String, String> groupLabels, List<Line> firing,
                               List<Line> resolved, int silenced) {
    }

    private final Settings settings;
    private final State state;
    /** Messages that were handed out and not yet reported on: the alerts they called firing. */
    private final Map<String, TreeSet<String>> inFlight = new TreeMap<>();
    long received, merged;

    public Router(Settings settings, State state) {
        this.settings = settings;
        this.state = state;
    }

    public synchronized void receive(List<Incoming> alerts, long now) {
        for (Incoming in : alerts) {
            received++;
            TreeMap<String, String> labels = new TreeMap<>(in.labels());
            String sender = labels.remove(settings.replicaLabel());
            if (sender == null) sender = "";
            String id = labels.toString();
            State.Alert a = state.alerts.get(id);
            boolean wasFiring = a != null && a.firing(now);
            if (a == null) {
                if (in.endsAt() <= now) continue;                    // the end of something we never heard of is no news
                a = new State.Alert();
                a.labels = labels;
                state.alerts.put(id, a);
            } else if (wasFiring && !a.endsAt.containsKey(sender)) merged++;
            if (!wasFiring) a.startsAt = in.startsAt();
            a.annotations = in.annotations();
            a.endsAt.put(sender, in.endsAt());
            if (a.group == null || !state.groups.containsKey(a.group)) a.group = groupOf(labels, now);
        }
    }

    private String groupOf(TreeMap<String, String> labels, long now) {
        String receiver = settings.routes().stream().filter(r -> Settings.matches(r.match(), labels)).map(Settings.Route::receiver)
                .findFirst().orElse(settings.defaultReceiver());
        TreeMap<String, String> common = new TreeMap<>();
        for (String l : settings.groupBy()) if (labels.containsKey(l)) common.put(l, labels.get(l));
        String key = receiver + common;
        state.groups.computeIfAbsent(key, k -> {
            State.Group g = new State.Group();
            g.labels = common;
            g.receiver = receiver;
            g.createdAt = now;
            // A group that comes back must not reuse message numbers, or its receiver would take the news for a repeat.
            g.sequence = now;
            return g;
        });
        return key;
    }

    /** What must be sent now. Each notification has to be answered with {@link #delivered} or {@link #failed}. */
    public synchronized List<Notification> due(long now) {
        state.silences.values().removeIf(s -> s.until() <= now);
        Map<String, List<Map.Entry<String, State.Alert>>> byGroup = new TreeMap<>();
        for (var e : state.alerts.entrySet()) byGroup.computeIfAbsent(e.getValue().group, k -> new ArrayList<>()).add(e);
        List<Notification> out = new ArrayList<>();
        for (Iterator<Map.Entry<String, State.Group>> it = state.groups.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            State.Group g = e.getValue();
            if (inFlight.containsKey(e.getKey())) continue;
            List<Line> firing = new ArrayList<>(), resolved = new ArrayList<>();
            TreeSet<String> firingIds = new TreeSet<>();
            int silenced = 0;
            boolean active = false;
            List<String> finished = new ArrayList<>();
            for (var member : byGroup.getOrDefault(e.getKey(), List.of())) {
                State.Alert a = member.getValue();
                boolean fires = a.firing(now), quiet = fires && (silenced(a) || inhibited(member.getKey(), a, now));
                active |= fires;
                if (quiet) silenced++;
                else if (fires) {
                    firing.add(line(a));
                    firingIds.add(member.getKey());
                } else if (g.notifiedFiring.contains(member.getKey())) resolved.add(line(a));
                else finished.add(member.getKey());
            }
            finished.forEach(state.alerts::remove);
            if (!active && resolved.isEmpty()) {                     // nobody was told, or everybody was told that it is over
                state.alerts.values().removeIf(a -> e.getKey().equals(a.group));
                it.remove();
                continue;
            }
            if (!isDue(g, firingIds, resolved, now)) continue;
            inFlight.put(e.getKey(), firingIds);
            // A retry says the same under the same key. If the alerts changed meanwhile it is another message and must not look like a repeat.
            String key = e.getKey() + "#" + g.sequence + "-" + Integer.toHexString(firingIds.hashCode() * 31 + resolved.hashCode());
            out.add(new Notification(key, e.getKey(), g.receiver, firing.isEmpty() ? "resolved" : "firing", g.labels, firing, resolved, silenced));
        }
        return out;
    }

    private boolean isDue(State.Group g, TreeSet<String> firing, List<Line> resolved, long now) {
        if (g.failures > 0) return now >= g.retryAt;
        boolean news = !resolved.isEmpty() || !g.notifiedFiring.containsAll(firing);
        if (g.notifiedAt == 0) return news && now - g.createdAt >= settings.groupWaitMs();
        if (news) return now - g.notifiedAt >= settings.groupIntervalMs();
        return !firing.isEmpty() && now - g.notifiedAt >= settings.repeatIntervalMs();
    }

    private static Line line(State.Alert a) {
        return new Line(a.labels, a.annotations, a.startsAt);
    }

    private boolean silenced(State.Alert a) {
        return state.silences.values().stream().anyMatch(s -> Settings.matches(s.match(), a.labels));
    }

    private boolean inhibited(String id, State.Alert target, long now) {
        for (Settings.Inhibition i : settings.inhibitions()) {
            if (!Settings.matches(i.target(), target.labels)) continue;
            for (var e : state.alerts.entrySet()) {
                State.Alert s = e.getValue();
                if (e.getKey().equals(id) || !s.firing(now) || !Settings.matches(i.source(), s.labels)) continue;
                if (i.equal().stream().allMatch(l -> java.util.Objects.equals(s.labels.get(l), target.labels.get(l)))) return true;
            }
        }
        return false;
    }

    public synchronized void delivered(Notification n, long now) {
        TreeSet<String> told = inFlight.remove(n.group());
        State.Group g = state.groups.get(n.group());
        if (g == null || told == null) return;
        g.notifiedAt = now;
        g.notifiedFiring = told;
        g.sequence++;
        g.failures = 0;
    }

    public synchronized void failed(Notification n, long now) {
        inFlight.remove(n.group());
        State.Group g = state.groups.get(n.group());
        if (g == null) return;
        long pause = Math.min(settings.retryMaxMs(), settings.retryMs() << Math.min(20, g.failures));
        g.failures++;
        g.retryAt = now + pause;
    }

    public synchronized void silence(State.Silence s) {
        state.silences.put(s.id(), s);
    }

    public synchronized boolean unsilence(String id) {
        return state.silences.remove(id) != null;
    }

    /** Runs {@code f} on the state while nothing changes it, for saving and for showing. */
    public synchronized <T> T read(java.util.function.Function<State, T> f) {
        return f.apply(state);
    }
}
