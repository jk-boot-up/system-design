package com.jkbootup.proximity.geo;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * What the four indexes share: the map from id to point, and one read-write lock.
 *
 * <p>A move is a removal and an insertion. Without the lock a search that runs at the same moment could see the point at both places or at
 * neither. With it a search sees all of a move or nothing of it. Searches share the lock and writes hold it for microseconds.
 */
abstract class LockedIndex implements SpatialIndex {
    /** First guess of {@link #nearest}, in metres: a city block. A larger one checks a thousand points in a city, a smaller one adds empty rounds elsewhere. */
    static final double FIRST_RADIUS = 100;

    private final Map<Long, Point> byId = new HashMap<>();
    private final ReadWriteLock lock = new ReentrantReadWriteLock();

    /** Called with the write lock held. */
    abstract void insert(Point p);

    /** Called with the write lock held; {@code p} is the exact point that was inserted. */
    abstract void delete(Point p);

    /** Called with the read lock held: offers every point that may lie within the radius. */
    abstract void collect(Query q, Collector to);

    @Override
    public final void put(Point p) {
        new LatLng(p.lat(), p.lng());                       // reject impossible positions before anything changes
        lock.writeLock().lock();
        try {
            Point old = byId.put(p.id(), p);
            if (old != null) delete(old);
            insert(p);
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public final boolean remove(long id) {
        lock.writeLock().lock();
        try {
            Point old = byId.remove(id);
            if (old != null) delete(old);
            return old != null;
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public final Point get(long id) {
        lock.readLock().lock();
        try { return byId.get(id); } finally { lock.readLock().unlock(); }
    }

    @Override
    public final int size() {
        lock.readLock().lock();
        try { return byId.size(); } finally { lock.readLock().unlock(); }
    }

    @Override
    public final Answer within(Query q) {
        Collector c = new Collector(q);
        lock.readLock().lock();
        try { collect(q, c); } finally { lock.readLock().unlock(); }
        return c.answer();
    }

    /**
     * Searches 100 m, then 200 m, 400 m and so on until enough points are inside. Everything inside a finished circle is known, so the nearest
     * k of it are the nearest k of the world. In a city the first circle is enough; in a desert the empty circles cost next to nothing.
     */
    @Override
    public Answer nearest(Query q) {
        int cells = 0, candidates = 0;
        for (double r = Math.min(FIRST_RADIUS, q.radius()); ; r = Math.min(r * 2, q.radius())) {
            Answer a = within(q.withRadius(r));
            cells += a.cells();
            candidates += a.candidates();
            if (a.matched() >= q.limit() || r >= q.radius()) return new Answer(a.hits(), a.matched(), cells, candidates);
        }
    }

    /** For subclasses that search in their own way. */
    final Answer reading(Query q, java.util.function.Consumer<Collector> search) {
        Collector c = new Collector(q);
        lock.readLock().lock();
        try { search.accept(c); } finally { lock.readLock().unlock(); }
        return c.answer();
    }
}
