package com.jkbootup.leaderboard.store;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisException;
import io.lettuce.core.RedisNoScriptException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

/** One Redis and the one connection this process keeps to it. Lettuce sends commands of all threads through it without waiting for answers in between. */
final class RedisNode implements AutoCloseable {
    /** A script with its fingerprint: Redis remembers scripts by it, so the text travels once. */
    record Script(String text, String sha) {
        static Script load(String name) {
            try (var in = Script.class.getResourceAsStream("/lua/" + name + ".lua")) {
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                return new Script(text, io.lettuce.core.codec.Base16.digest(text.getBytes(StandardCharsets.UTF_8)));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    final String address;
    private final RedisClient client;
    private final AtomicBoolean connecting = new AtomicBoolean();
    private volatile StatefulRedisConnection<String, String> connection;

    RedisNode(String address, Duration timeout) {
        this.address = address;
        int colon = address.lastIndexOf(':');
        client = RedisClient.create(RedisURI.builder().withHost(address.substring(0, colon)).withPort(Integer.parseInt(address.substring(colon + 1)))
                .withTimeout(timeout).build());
        client.setOptions(ClientOptions.builder()
                // Without a connection, fail now. The default queues commands, and every request would hang until its timeout.
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .socketOptions(SocketOptions.builder().connectTimeout(timeout).build())
                .timeoutOptions(TimeoutOptions.enabled(timeout)).build());
        connect();
    }

    /** A Redis that is down when the service starts must not stop the service, so the connection is made when it can be, by one thread at a time. */
    private void connect() {
        if (connection != null || !connecting.compareAndSet(false, true)) return;
        client.connectAsync(io.lettuce.core.codec.StringCodec.UTF8, uri()).whenComplete((c, e) -> {
            if (c != null) connection = c;
            connecting.set(false);
        });
    }

    private RedisURI uri() {
        int colon = address.lastIndexOf(':');
        return RedisURI.create(address.substring(0, colon), Integer.parseInt(address.substring(colon + 1)));
    }

    RedisAsyncCommands<String, String> commands() {
        StatefulRedisConnection<String, String> c = connection;
        if (c == null) {
            connect();
            throw new BoardUnavailableException("no connection to Redis at " + address);
        }
        return c.async();
    }

    /** Runs a script by fingerprint, and sends the text only if this Redis does not know it (it is new, or it restarted). */
    CompletionStage<List<String>> run(Script script, List<String> keys, String... args) {
        String[] k = keys.toArray(String[]::new);
        RedisAsyncCommands<String, String> redis = commands();
        CompletableFuture<List<String>> out = new CompletableFuture<>();
        redis.<List<String>>evalsha(script.sha(), ScriptOutputType.MULTI, k, args).whenComplete((v, e) -> {
            if (e == null) out.complete(v);
            else if (e instanceof RedisNoScriptException) redis.<List<String>>eval(script.text(), ScriptOutputType.MULTI, k, args).whenComplete((v2, e2) -> {
                if (e2 == null) out.complete(v2); else out.completeExceptionally(e2);
            });
            else out.completeExceptionally(e);
        });
        return out;
    }

    boolean ping() {
        try {
            return "PONG".equals(commands().ping().toCompletableFuture().join());
        } catch (BoardUnavailableException | RedisException | java.util.concurrent.CompletionException e) {
            return false;
        }
    }

    @Override public void close() { client.shutdown(Duration.ZERO, Duration.ofSeconds(1)); }
}
