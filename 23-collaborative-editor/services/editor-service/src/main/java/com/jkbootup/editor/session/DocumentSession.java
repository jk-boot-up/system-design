package com.jkbootup.editor.session;

import com.jkbootup.editor.bus.DocumentBus;
import com.jkbootup.editor.core.Admission;
import com.jkbootup.editor.core.Codec;
import com.jkbootup.editor.core.Id;
import com.jkbootup.editor.core.PresenceBoard;
import com.jkbootup.editor.core.Replica;
import com.jkbootup.editor.core.Update;
import com.jkbootup.editor.store.DocumentLoader;
import com.jkbootup.editor.store.DocumentStore;
import com.jkbootup.editor.store.Role;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One document that is open on this server. All that happens to it goes through one inbox and is done by one thread, so the document itself needs no
 * locks, and updates that arrive while a transaction runs share the next one.
 *
 * <p>The rule that keeps everything simple: this replica holds exactly the updates 1 to {@code seq} of the log, and every client gets updates in the
 * order of the log without a gap. The merge would be right in any order; the order makes "what am I missing" a single number.
 */
public final class DocumentSession {
    private static final Logger log = LoggerFactory.getLogger(DocumentSession.class);
    private static final int MAX_INBOX = 10_000;

    sealed interface Command {
        record Join(Client client, long seq, int site) implements Command { }

        record Submit(Client client, Update update) implements Command { }

        record Move(Client client, Id anchor, Id head) implements Command { }

        record Ping(Client client) implements Command { }

        record Leave(Client client) implements Command { }

        record Heard(Wire.Heard message) implements Command { }

        /** What the regular look at the database found; null means the document was deleted. */
        record Observed(DocumentStore.Head head) implements Command { }
    }

    private static final class Member {
        final Client client;
        Role role;

        Member(Client client, Role role) {
            this.client = client;
            this.role = role;
        }
    }

    private final UUID document;
    private final DocumentStore store;
    private final DocumentBus bus;
    private final SessionSettings settings;
    private final MeterRegistry metrics;
    private final LongSupplier clock;
    private final Runnable onClosed;

    private final LinkedBlockingQueue<Command> inbox = new LinkedBlockingQueue<>();
    private boolean closed;             // guarded by inbox

    // everything below belongs to the session's thread
    private final Map<String, Member> members = new LinkedHashMap<>();
    private final Map<Integer, String> siteOwners = new HashMap<>();
    private final PresenceBoard presence;
    private final List<String> goneHere = new ArrayList<>();
    private Replica replica;
    private long seq;
    private long snapshotSeq;
    private int accessVersion = -1;
    private String snapshotJson;
    private long snapshotJsonSeq = -1;
    private long lastPresence;
    private long lastRenewal;
    private long emptySince;

    DocumentSession(UUID document, DocumentStore store, DocumentBus bus, SessionSettings settings, MeterRegistry metrics, LongSupplier clock, Runnable onClosed) {
        this.document = document;
        this.store = store;
        this.bus = bus;
        this.settings = settings;
        this.metrics = metrics;
        this.clock = clock;
        this.onClosed = onClosed;
        this.presence = new PresenceBoard(settings.presenceLeaseMs());
        this.emptySince = clock.getAsLong();
        this.lastRenewal = emptySince;
    }

    /** False if the session has just closed; the caller then opens a new one. */
    boolean offer(Command c) {
        synchronized (inbox) {
            if (closed) return false;
            if (c instanceof Command.Submit s && inbox.size() > MAX_INBOX) {
                metrics.counter("editor.updates", "result", "overload").increment();
                s.client().send(Wire.retry(1_000));
                return true;
            }
            inbox.add(c);
            return true;
        }
    }

    void run() {
        bus.subscribe(document);
        List<Command> commands = new ArrayList<>();
        while (true) {
            try {
                Command next = inbox.poll(settings.presenceEveryMs(), TimeUnit.MILLISECONDS);
                if (next != null) {
                    commands.add(next);
                    inbox.drainTo(commands, settings.maxBatch() - 1);
                }
                step(commands);
            } catch (InterruptedException stop) {
                break;
            } catch (RuntimeException e) {
                log.error("document {}: a step failed", document, e);
                closeAll(CloseCodes.TRY_AGAIN, "internal error");
                replica = null;             // whatever went wrong, the next client gets a document read afresh from the log
                seq = 0;
                snapshotJsonSeq = -1;
            }
            commands.clear();
            if (closeIfIdle()) break;
        }
        bus.unsubscribe(document);
        onClosed.run();
    }

    /** One turn of the loop. Tests call it directly. */
    void step(List<Command> commands) {
        List<Command.Submit> submits = new ArrayList<>();
        long heardHead = 0;
        for (Command c : commands) {
            switch (c) {
                case Command.Submit s -> submits.add(s);
                case Command.Heard(var m) -> {
                    heardHead = Math.max(heardHead, m.head());
                    m.presence().changed().forEach(p -> presence.put(p, false, clock.getAsLong()));
                    m.presence().gone().forEach(presence::remove);
                }
                case Command.Observed(var head) -> {
                    if (head == null) {
                        closeAll(CloseCodes.GONE, "the document was deleted");
                    } else {
                        heardHead = Math.max(heardHead, head.seq());
                        checkAccess(head.accessVersion());
                    }
                }
                case Command.Move(var client, var anchor, var at) -> {
                    if (members.containsKey(client.id())) presence.put(new PresenceBoard.Presence(client.id(), client.user(), anchor, at), true, clock.getAsLong());
                }
                case Command.Ping(var client) -> client.send(Wire.pong(seq));
                case Command.Join join -> {
                    store(submits);          // an update that came before the newcomer is in the document that the newcomer gets
                    submits.clear();
                    join(join);
                }
                case Command.Leave(var client) -> leave(client);
            }
        }
        store(submits);
        if (heardHead > seq && replica != null) catchUpQuietly();
        tellPresence();
    }

    // ---------- coming and going ----------

    private void join(Command.Join j) {
        Client client = j.client();
        try {
            Role role = store.role(document, client.user()).orElse(null);
            if (role == null) {
                client.close(CloseCodes.NO_ACCESS, "no access to this document");
                return;
            }
            if (replica == null) open();
            else deliver(store.updatesAfter(document, seq, Integer.MAX_VALUE));     // the client may have seen more on another server than this one has
            int site = 0;
            if (role.mayWrite()) site = j.site() > 0 && owns(client.user(), j.site()) ? j.site() : store.newSite(document, client.user());
            if (site > 0) siteOwners.put(site, client.user());
            client.send(Wire.welcome(client.id(), name(role), site, seq, missing(j.seq()), presence.all()));
            members.put(client.id(), new Member(client, role));
            presence.put(new PresenceBoard.Presence(client.id(), client.user(), null, null), true, clock.getAsLong());
        } catch (NoSuchElementException e) {
            client.close(CloseCodes.GONE, "no such document");
        } catch (RuntimeException e) {
            log.warn("document {} cannot be opened: {}", document, e.toString());
            client.close(CloseCodes.TRY_AGAIN, "the document cannot be opened now");
        }
    }

    private void open() {
        Timer.Sample time = Timer.start(metrics);
        DocumentLoader.Loaded l = DocumentLoader.load(store, document);
        if (l.damagedSnapshots() > 0) metrics.counter("editor.snapshots.damaged").increment(l.damagedSnapshots());
        replica = l.replica();
        seq = l.seq();
        snapshotSeq = l.snapshotSeq();
        time.stop(metrics.timer("editor.open"));
    }

    /** Either the updates that the client has not seen, or the whole document if those are too many or not in the log any more. */
    private String missing(long clientSeq) {
        if (clientSeq > 0 && clientSeq <= seq && seq - clientSeq <= settings.catchUpByLog()) {
            List<DocumentStore.Stored> since = clientSeq == seq ? List.of() : store.updatesAfter(document, clientSeq, (int) (seq - clientSeq));
            if (since.size() == seq - clientSeq) {
                metrics.counter("editor.catchups", "by", "log").increment();
                return "\"items\":[" + String.join(",", since.stream().map(u -> Wire.item(u.seq(), u.update())).toList()) + "]";
            }
        }
        metrics.counter("editor.catchups", "by", "snapshot").increment();
        if (snapshotJsonSeq != seq) {           // after a restart hundreds of clients ask for the same text
            snapshotJson = Wire.snapshot(replica);
            snapshotJsonSeq = seq;
        }
        return "\"snapshot\":" + snapshotJson;
    }

    private boolean owns(String user, int site) {
        return user.equals(siteOwners.computeIfAbsent(site, s -> store.siteOwner(document, s).orElse(null)));
    }

    private void leave(Client client) {
        if (members.remove(client.id()) == null) return;
        presence.remove(client.id());
        goneHere.add(client.id());
        if (members.isEmpty()) emptySince = clock.getAsLong();
    }

    private void checkAccess(int version) {
        if (version == accessVersion) return;
        for (Member m : List.copyOf(members.values())) {
            Role now = store.role(document, m.client.user()).orElse(null);
            if (now == null) {
                m.client.close(CloseCodes.NO_ACCESS, "your access was taken away");
                leave(m.client);
            } else if (now != m.role) {
                m.role = now;
                // a new editor needs a site, so it connects again; a new viewer is told and refused from now on
                if (now.mayWrite()) m.client.close(CloseCodes.RESTART, "your role changed");
                else m.client.send(Wire.role(name(now)));
            }
        }
        accessVersion = version;
    }

    // ---------- storing and telling ----------

    private record Placed(Client from, long seq, Update update) { }

    private void store(List<Command.Submit> submits) {
        List<Command.Submit> allowed = new ArrayList<>();
        for (Command.Submit s : submits) {
            Member m = members.get(s.client().id());
            if (m == null) continue;
            if (!m.role.mayWrite()) reject(s.client(), "read-only", "you may read this document but not change it");
            else allowed.add(s);
        }
        if (allowed.isEmpty()) return;
        Map<Client, List<String>> answers = new LinkedHashMap<>();
        List<Placed> placed = new ArrayList<>();
        Timer.Sample time = Timer.start(metrics);
        try {
            store.append(document, locked -> {
                if (locked.headSeq() > seq) deliver(locked.after(seq));     // committed by another server; now this replica is the head of the log
                Admission admission = new Admission(replica, settings.limits());
                for (Command.Submit s : allowed) {
                    if (!owns(s.client().user(), s.update().site())) {
                        answer(answers, s.client(), Wire.error("not-your-site", "site " + s.update().site() + " belongs to somebody else"));
                        continue;
                    }
                    switch (admission.consider(s.update())) {
                        case Admission.Decision.Accept(var update) -> placed.add(new Placed(s.client(), locked.append(update), update));
                        case Admission.Decision.Duplicate(int next) -> answer(answers, s.client(), Wire.stored(s.update().site(), next));
                        case Admission.Decision.Reject(var code, var detail) -> answer(answers, s.client(), Wire.error(code, detail));
                    }
                }
                return null;
            });
        } catch (NoSuchElementException e) {
            closeAll(CloseCodes.GONE, "the document was deleted");
            return;
        } catch (RuntimeException e) {
            // Nothing was applied here, so nothing has to be taken back. If the transaction did commit before the connection broke, its updates come
            // back with the next look at the log, and the copies that the clients send again are recognised by their counters.
            log.warn("document {}: {} updates could not be stored: {}", document, allowed.size(), e.toString());
            metrics.counter("editor.updates", "result", "failed").increment(allowed.size());
            allowed.stream().map(Command.Submit::client).distinct().forEach(c -> c.send(Wire.retry(1_000)));
            return;
        }
        time.stop(Timer.builder("editor.commit").publishPercentileHistogram().register(metrics));
        DistributionSummary.builder("editor.commit.batch").register(metrics).record(allowed.size());
        metrics.counter("editor.updates", "result", "stored").increment(placed.size());
        metrics.counter("editor.updates", "result", "not-stored").increment(allowed.size() - placed.size());

        for (Placed p : placed) apply(p.seq(), p.update());
        tell(placed);
        answers.forEach((client, messages) -> messages.forEach(client::send));
        if (!placed.isEmpty()) {
            bus.publish(document, Wire.busHead(settings.node(), seq));
            snapshotIfDue();
        }
    }

    private static void answer(Map<Client, List<String>> answers, Client client, String message) {
        answers.computeIfAbsent(client, c -> new ArrayList<>()).add(message);
    }

    private void reject(Client client, String code, String detail) {
        metrics.counter("editor.updates", "result", "not-stored").increment();
        client.send(Wire.error(code, detail));
    }

    private void apply(long at, Update update) {
        if (at != seq + 1) throw new IllegalStateException("update " + at + " cannot follow " + seq);
        replica.receive(update);
        if (replica.waiting() > 0) throw new IllegalStateException("update " + at + " builds on nothing");
        seq = at;
    }

    /** Updates that another server stored. */
    private void deliver(List<DocumentStore.Stored> updates) {
        if (updates.isEmpty()) return;
        for (DocumentStore.Stored u : updates) apply(u.seq(), u.update());
        tell(updates.stream().map(u -> new Placed(null, u.seq(), u.update())).toList());
    }

    private void tell(List<Placed> placed) {
        if (placed.isEmpty() || members.isEmpty()) return;
        List<String> items = placed.stream().map(p -> Wire.item(p.seq(), p.update())).toList();
        String forAll = Wire.updates(items);        // one string for everybody but the authors
        for (Member m : members.values()) {
            List<String> own = null;
            for (int i = 0; i < placed.size(); i++) {
                if (placed.get(i).from() != m.client) continue;
                if (own == null) own = new ArrayList<>(items);
                own.set(i, Wire.receipt(placed.get(i).seq(), placed.get(i).update()));
            }
            m.client.send(own == null ? forAll : Wire.updates(own));
        }
    }

    private void catchUpQuietly() {
        try {
            deliver(store.updatesAfter(document, seq, Integer.MAX_VALUE));
        } catch (RuntimeException e) {
            log.warn("document {}: cannot read the log now: {}", document, e.toString());      // the next look at the database tries again
        }
    }

    private void snapshotIfDue() {
        if (seq - snapshotSeq < settings.snapshotEvery()) return;
        try {
            byte[] body = metrics.timer("editor.snapshot.encode").record(() -> Codec.encode(replica));
            store.saveSnapshot(document, new DocumentStore.Snapshot(seq, body));
            snapshotSeq = seq;
            DistributionSummary.builder("editor.snapshot.bytes").register(metrics).record(body.length);
        } catch (RuntimeException e) {
            log.warn("document {}: no snapshot at {}: {}", document, seq, e.toString());       // the log still has everything; try again with the next update
        }
    }

    // ---------- presence ----------

    private void tellPresence() {
        long now = clock.getAsLong();
        if (now - lastPresence < settings.presenceEveryMs()) return;
        lastPresence = now;
        presence.expire(now);
        PresenceBoard.Delta d = presence.drain();
        if (!d.isEmpty()) {
            String message = Wire.presence(d);
            members.values().forEach(m -> m.client.send(message));
        }
        boolean renew = now - lastRenewal >= settings.presenceLeaseMs() / 3;
        List<PresenceBoard.Presence> mine = renew ? presence.local() : d.changed().stream().filter(p -> members.containsKey(p.id())).toList();
        if (renew) lastRenewal = now;
        if (!mine.isEmpty() || !goneHere.isEmpty()) {
            bus.publish(document, Wire.busPresence(settings.node(), new PresenceBoard.Delta(mine, List.copyOf(goneHere))));
            goneHere.clear();
        }
    }

    // ---------- the end ----------

    private boolean closeIfIdle() {
        if (!members.isEmpty() || clock.getAsLong() - emptySince < settings.idleMs()) return false;
        synchronized (inbox) {
            if (!inbox.isEmpty()) return false;
            closed = true;
            return true;
        }
    }

    private void closeAll(int code, String reason) {
        List.copyOf(members.values()).forEach(m -> {
            m.client.close(code, reason);
            leave(m.client);
        });
    }

    private static String name(Role role) {
        return role.name().toLowerCase(java.util.Locale.ROOT);
    }

    // ---------- for tests ----------

    long seq() {
        return seq;
    }

    String text() {
        return replica.text();
    }
}
