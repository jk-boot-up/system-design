package com.jkbootup.typeahead.service;

import com.jkbootup.typeahead.TypeaheadProperties;
import com.jkbootup.typeahead.core.Trie;
import com.jkbootup.typeahead.store.QueryStore;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Holds the trie being served. A new trie is built off to the side from the database and swapped in with one atomic reference write, so
 * readers never wait and never see a half-built structure. Each node builds its own, from the same table, so nodes converge within one
 * rebuild interval without talking to each other.
 */
@Service
public class SnapshotService {
    private static final Logger log = LoggerFactory.getLogger(SnapshotService.class);

    public record Snapshot(Trie trie, String version, Instant builtAt) {}

    private final QueryStore store;
    private final TypeaheadProperties props;
    private final Clock clock;
    private final AtomicReference<Snapshot> current = new AtomicReference<>(new Snapshot(Trie.build(List.of(), 10), "empty", Instant.EPOCH));

    public SnapshotService(QueryStore store, TypeaheadProperties props, Clock clock) {
        this.store = store;
        this.props = props;
        this.clock = clock;
    }

    @PostConstruct
    void initial() {
        try { rebuild(); } catch (RuntimeException e) { log.warn("initial build failed, serving an empty trie until the next attempt: {}", e.toString()); }
    }

    public Snapshot current() { return current.get(); }

    @Scheduled(fixedDelayString = "${typeahead.rebuild-interval:30s}", initialDelayString = "${typeahead.rebuild-interval:30s}")
    void tick() {
        if (!props.jobsEnabled()) return;
        try {
            Snapshot s = current.get();
            boolean stale = clock.instant().isAfter(s.builtAt().plus(props.maxSnapshotAge()));
            if (stale || !store.dataVersion().equals(s.version())) rebuild();
        } catch (RuntimeException e) {
            log.warn("rebuild failed, keeping the previous trie: {}", e.toString());
        }
    }

    /** Rebuilds now (also what the admin endpoint calls). Synchronized: one build at a time per node. */
    public synchronized Snapshot rebuild() {
        Instant now = clock.instant();
        String version = store.dataVersion();
        Set<String> blocked = store.blocked();
        List<Trie.Entry> entries = new ArrayList<>();
        store.streamEffective(now, props.halfLife().toSeconds(), props.minScore(), (q, s) -> { if (!isBlocked(q, blocked)) entries.add(new Trie.Entry(q, s)); });
        Trie trie = Trie.build(entries, props.maxK());
        Snapshot s = new Snapshot(trie, version, now);
        current.set(s);
        log.info("trie built: {} queries, version {}", trie.size(), version);
        return s;
    }

    /** A query is blocked if it contains a blocked term as a whole word or phrase. */
    static boolean isBlocked(String query, Set<String> blocked) {
        if (blocked.isEmpty()) return false;
        String padded = " " + query + " ";
        for (String t : blocked) if (padded.contains(" " + t + " ")) return true;
        return false;
    }
}
