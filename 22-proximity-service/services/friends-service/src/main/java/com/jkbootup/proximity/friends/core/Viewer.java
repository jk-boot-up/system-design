package com.jkbootup.proximity.friends.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What one connected person sees: which friends are near. The person's own exact position stays in here and is sent to nobody.
 *
 * <p>Every {@link Sight} is a complete statement ("near, at this spot" or "not near"), not a step ("came closer"). A slow connection may therefore
 * skip all but the newest one for each friend and still end up right.
 */
public final class Viewer {
    /** @param position null when the friend is not near */
    public record Sight(String friend, Position position, double distance) {
        public boolean near() { return position != null; }
    }

    private final double enterMetres, leaveMetres;
    private final Set<String> friends = new HashSet<>();
    private final Map<String, Position> known = new HashMap<>();
    private final Set<String> near = new HashSet<>();
    private Geo.Spot self;

    /** @param leaveMetres larger than {@code enterMetres}: somebody who walks along the border must not blink in and out */
    public Viewer(double enterMetres, double leaveMetres) {
        if (leaveMetres < enterMetres) throw new IllegalArgumentException("leaving must not be nearer than entering");
        this.enterMetres = enterMetres;
        this.leaveMetres = leaveMetres;
    }

    /** Replaces the list of friends. A friend who is no longer one disappears at once. */
    public synchronized List<Sight> friends(Collection<String> now) {
        List<Sight> out = new ArrayList<>();
        for (String f : List.copyOf(friends)) if (!now.contains(f)) { friends.remove(f); gone(f).ifPresent(out::add); }
        friends.addAll(now);
        return out;
    }

    public synchronized List<Sight> moved(Geo.Spot to) {
        self = to;
        List<Sight> out = new ArrayList<>();
        for (Position p : known.values()) {
            boolean before = near.contains(p.user());
            Optional<Sight> s = look(p);
            // The app knows its own position and the friend's: while nobody enters or leaves there is nothing to tell.
            if (s.isPresent() && s.get().near() != before) out.add(s.get());
        }
        return out;
    }

    public synchronized Optional<Sight> friendMoved(Position p) {
        if (!friends.contains(p.user())) return Optional.empty();         // the last messages of a friendship that has just ended
        Position old = known.get(p.user());
        if (old != null && old.at() >= p.at()) return Optional.empty();   // twice, or late
        known.put(p.user(), p);
        return look(p);
    }

    /** The friend shares nothing any more. A position newer than {@code asOf} stays: the news is older than it. */
    public synchronized Optional<Sight> friendGone(String friend, long asOf) {
        Position p = known.get(friend);
        return p == null || p.at() > asOf ? Optional.empty() : gone(friend);
    }

    private Optional<Sight> gone(String friend) {
        known.remove(friend);
        return near.remove(friend) ? Optional.of(new Sight(friend, null, 0)) : Optional.empty();
    }

    private Optional<Sight> look(Position p) {
        if (self == null) return Optional.empty();
        double d = Geo.distance(self, p.spot());
        boolean was = near.contains(p.user());
        if (d <= (was ? leaveMetres : enterMetres)) {
            near.add(p.user());
            return Optional.of(new Sight(p.user(), p, d));
        }
        return was && near.remove(p.user()) ? Optional.of(new Sight(p.user(), null, 0)) : Optional.empty();
    }

    public synchronized Set<String> near() { return Set.copyOf(near); }

    public synchronized Set<String> friends() { return Set.copyOf(friends); }
}
