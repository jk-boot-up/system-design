package com.jkbootup.proximity.friends;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Predicate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A phone with an open connection to one node; remembers all it was told. */
final class Phone implements WebSocket.Listener, AutoCloseable {
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = new JsonMapper();

    final List<JsonNode> heard = Collections.synchronizedList(new ArrayList<>());
    final CompletableFuture<Integer> closed = new CompletableFuture<>();
    private final StringBuilder part = new StringBuilder();
    private final WebSocket socket;

    Phone(int port, String token) {
        socket = HTTP.newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + port + "/ws/friends"), this).join();
        if (token != null) { say("{\"type\":\"hello\",\"token\":\"" + token + "\"}"); hears(m -> m.path("type").asString("").equals("welcome")); }
    }

    void say(String text) { socket.sendText(text, true).join(); }

    void at(double lat, double lng) { say("{\"type\":\"position\",\"lat\":" + lat + ",\"lng\":" + lng + "}"); }

    @Override
    public CompletionStage<?> onText(WebSocket s, CharSequence text, boolean last) {
        part.append(text);
        if (last) { heard.add(JSON.readTree(part.toString())); part.setLength(0); }
        s.request(1);
        return null;
    }

    @Override public CompletionStage<?> onClose(WebSocket s, int code, String reason) { closed.complete(code); return null; }

    @Override public void onError(WebSocket s, Throwable e) { closed.complete(-1); }

    JsonNode hears(Predicate<JsonNode> what) {
        long end = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < end) {
            synchronized (heard) { for (JsonNode m : heard) if (what.test(m)) return m; }
            try { Thread.sleep(20); } catch (InterruptedException e) { throw new IllegalStateException(e); }
        }
        throw new AssertionError("not heard; heard only " + heard);
    }

    JsonNode sees(String friend, boolean near) { return hears(m -> m.path("user").asString("").equals(friend) && m.path("type").asString("").equals("friend") && m.path("near").asBoolean() == near); }

    boolean everHeardOf(String friend) { synchronized (heard) { return heard.stream().anyMatch(m -> m.path("type").asString("").equals("friend") && m.path("user").asString("").equals(friend)); } }

    @Override public void close() { socket.abort(); }
}
