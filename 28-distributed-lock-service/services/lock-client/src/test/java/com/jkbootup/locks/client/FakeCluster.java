package com.jkbootup.locks.client;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/** Two HTTP servers that answer what the test says, to see how the client reacts. */
final class FakeCluster implements AutoCloseable {
    record Seen(int node, String method, String path, String body) { }

    record Say(int status, String body) { }

    interface Script {
        /** Null means: hang up without an answer. */
        Say answer(Seen request);
    }

    final List<Seen> seen = new CopyOnWriteArrayList<>();
    private final HttpServer[] servers = new HttpServer[2];
    volatile Script script;

    FakeCluster(Script script) throws IOException {
        this.script = script;
        for (int i = 0; i < 2; i++) {
            int node = i + 1;
            servers[i] = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            servers[i].setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            servers[i].createContext("/", x -> {
                Seen s = new Seen(node, x.getRequestMethod(), x.getRequestURI().getPath(), new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                seen.add(s);
                Say say = this.script.answer(s);
                if (say != null) {
                    byte[] b = say.body.getBytes(StandardCharsets.UTF_8);
                    x.sendResponseHeaders(say.status, b.length == 0 ? -1 : b.length);
                    x.getResponseBody().write(b);
                }
                x.close();
            });
            servers[i].start();
        }
    }

    String nodes() {
        return "1=http://127.0.0.1:" + servers[0].getAddress().getPort() + ",2=http://127.0.0.1:" + servers[1].getAddress().getPort();
    }

    @Override
    public void close() {
        for (HttpServer s : servers) s.stop(0);
    }
}
