package com.jkbootup.editor.session;

import com.jkbootup.editor.bus.DocumentBus;
import com.jkbootup.editor.core.Id;
import com.jkbootup.editor.core.Update;
import com.jkbootup.editor.store.DocumentStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The documents that are open on this server, each with its own virtual thread. */
public final class SessionRegistry {
    private static final Logger log = LoggerFactory.getLogger(SessionRegistry.class);

    private final ConcurrentHashMap<UUID, DocumentSession> sessions = new ConcurrentHashMap<>();
    private final DocumentStore store;
    private final DocumentBus bus;
    private final SessionSettings settings;
    private final MeterRegistry metrics;
    private final LongSupplier clock;

    public SessionRegistry(DocumentStore store, DocumentBus bus, SessionSettings settings, MeterRegistry metrics, LongSupplier clock) {
        this.store = store;
        this.bus = bus;
        this.settings = settings;
        this.metrics = metrics;
        this.clock = clock;
        metrics.gaugeMapSize("editor.documents.open", List.of(), sessions);
        bus.onMessage(this::heard);
    }

    public void join(UUID document, Client client, long seq, int site) {
        DocumentSession.Command.Join join = new DocumentSession.Command.Join(client, seq, site);
        while (!sessions.computeIfAbsent(document, this::start).offer(join)) Thread.onSpinWait();     // it closed at this very moment
    }

    private DocumentSession start(UUID document) {
        DocumentSession[] self = new DocumentSession[1];
        self[0] = new DocumentSession(document, store, bus, settings, metrics, clock, () -> sessions.remove(document, self[0]));
        Thread.ofVirtual().name("document-" + document).start(self[0]::run);
        return self[0];
    }

    public void submit(UUID document, Client client, Update update) {
        send(document, new DocumentSession.Command.Submit(client, update));
    }

    public void move(UUID document, Client client, Id anchor, Id head) {
        send(document, new DocumentSession.Command.Move(client, anchor, head));
    }

    public void ping(UUID document, Client client) {
        send(document, new DocumentSession.Command.Ping(client));
    }

    public void leave(UUID document, Client client) {
        send(document, new DocumentSession.Command.Leave(client));
    }

    private void heard(UUID document, String message) {
        Wire.Heard h = Wire.heard(message);
        if (!h.node().equals(settings.node())) send(document, new DocumentSession.Command.Heard(h));
    }

    private void send(UUID document, DocumentSession.Command c) {
        DocumentSession s = sessions.get(document);
        if (s != null) s.offer(c);
    }

    /**
     * The regular look at the database: one question for all open documents together. It finds what a lost message would have told, and changes of
     * access. With a working bus it is only a safety net, so once in two seconds is enough.
     */
    public void observe() {
        List<UUID> open = List.copyOf(sessions.keySet());
        if (open.isEmpty()) return;
        try {
            var heads = store.heads(open);
            open.forEach(d -> send(d, new DocumentSession.Command.Observed(heads.get(d))));
        } catch (RuntimeException e) {
            log.warn("cannot look at the documents now: {}", e.toString());
        }
    }

    public int open() {
        return sessions.size();
    }
}
