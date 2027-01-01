package com.jkbootup.payment.service;

import com.jkbootup.payment.core.OperationType;
import com.jkbootup.payment.core.Reconciler.Row;
import com.jkbootup.payment.provider.ProviderGateway;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/** A provider that keeps its promise (one key, one movement) and answers as the test tells it to. The script is chosen by card token, so tests do not disturb each other. */
final class ScriptedProvider implements ProviderGateway {
    final Map<UUID, Answer> done = new ConcurrentHashMap<>();
    final Map<UUID, AtomicInteger> calls = new ConcurrentHashMap<>();
    final Map<String, Function<Command, Answer>> scripts = new ConcurrentHashMap<>();
    final Map<LocalDate, List<Row>> reports = new ConcurrentHashMap<>();
    private final Map<String, String> tokenOfCharge = new ConcurrentHashMap<>();

    /** Does it, once, and says so. */
    Answer perform(Command c) {
        return done.computeIfAbsent(c.operationId(), id -> {
            String ref = c.type() == OperationType.AUTHORIZE ? "ch_" + id : c.type() + "_" + id;
            if (c.type() == OperationType.AUTHORIZE) tokenOfCharge.put(ref, c.cardToken());
            return new Answer.Succeeded(ref, c.amount());
        });
    }

    @Override public Answer execute(Command c) {
        calls.computeIfAbsent(c.operationId(), _ -> new AtomicInteger()).incrementAndGet();
        var script = scripts.get(c.cardToken());
        return script == null ? perform(c) : script.apply(c);
    }
    @Override public Answer lookup(UUID id) { return done.getOrDefault(id, new Answer.NeverSeen()); }
    @Override public List<Row> settlementReport(LocalDate day) { return reports.getOrDefault(day, List.of()); }
    int calls(UUID operation) { var n = calls.get(operation); return n == null ? 0 : n.get(); }
}
