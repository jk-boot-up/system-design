package com.jkbootup.judge.runner.sandbox;

import java.io.IOException;
import java.util.function.Consumer;

/**
 * Lets one conversation in after the other. If that fails, it waits a little longer each time, and after {@link #PATIENCE} failures in a row it gives up: a supervisor that is alive but
 * cannot be reached looks healthy from outside and is worth less than one that ends and is started again.
 */
final class AcceptLoop<T> {
    interface Door<T> { T next() throws IOException; }
    interface Host<T> { void serve(T guest) throws IOException, InterruptedException; }
    interface Pause { void of(long millis) throws InterruptedException; }

    static final int PATIENCE = 6;
    private final Door<T> door;
    private final Host<T> host;
    private final Pause pause;
    private final Consumer<String> log;

    AcceptLoop(Door<T> door, Host<T> host, Pause pause, Consumer<String> log) {
        this.door = door;
        this.host = host;
        this.pause = pause;
        this.log = log;
    }

    void run() throws IOException, InterruptedException {
        int failures = 0;
        while (true) {
            T guest;
            try {
                guest = door.next();
                failures = 0;
            } catch (IOException e) {
                failures++;
                log.accept("cannot let anybody in (" + failures + " of " + PATIENCE + "): " + e.getMessage());
                if (failures == PATIENCE) throw new Deaf(e);
                pause.of(50L << failures);
                continue;
            }
            host.serve(guest);
        }
    }

    static final class Deaf extends RuntimeException {
        Deaf(IOException cause) { super(cause); }
    }
}
