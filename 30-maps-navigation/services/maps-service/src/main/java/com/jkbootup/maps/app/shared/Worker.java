package com.jkbootup.maps.app.shared;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * A thread that does one thing for ever. When it fails it starts again from the beginning after a short pause, so a broker that is away for ten
 * minutes costs ten minutes of fresh traffic and no restart.
 */
public abstract class Worker implements SmartLifecycle {
    protected final Logger log = LoggerFactory.getLogger(getClass());
    private volatile boolean running;
    private Thread thread;

    /** Works until {@link #isRunning()} is false. */
    protected abstract void work() throws Exception;

    @Override public void start() {
        running = true;
        thread = Thread.ofPlatform().name(getClass().getSimpleName()).start(() -> {
            for (long pause = 500; running; pause = Math.min(10_000, pause * 2)) {
                long began = System.nanoTime();
                try { work(); }
                catch (InterruptedException e) { return; }
                catch (Exception e) { if (running) log.warn("stopped by {}; trying again", e.toString()); }
                if (System.nanoTime() - began > 30_000_000_000L) pause = 500;
                try { if (running) Thread.sleep(pause); } catch (InterruptedException e) { return; }
            }
        });
    }

    /** The loops wait at most half a second at a time, so they notice this by themselves and close their connections properly. */
    @Override public void stop() {
        running = false;
        try { if (thread != null && !thread.join(java.time.Duration.ofSeconds(5))) thread.interrupt(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    @Override public boolean isRunning() { return running; }
}
