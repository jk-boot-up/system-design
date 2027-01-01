package com.jkbootup.scheduler.node;

import com.jkbootup.scheduler.store.FireStore;
import com.jkbootup.scheduler.store.JobStore;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.function.Consumer;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Receives PostgreSQL notifications on a connection of its own. They make things fast, never correct: every one of them may be lost. */
final class Listener implements Runnable {
    interface Connector { Connection open() throws SQLException; }

    private static final Logger log = LoggerFactory.getLogger(Listener.class);

    private final Connector connector;
    private final Runnable taskReady, reconnected;
    private final Consumer<UUID> jobChanged;

    Listener(Connector connector, Runnable taskReady, Consumer<UUID> jobChanged, Runnable reconnected) {
        this.connector = connector; this.taskReady = taskReady; this.jobChanged = jobChanged; this.reconnected = reconnected;
    }

    @Override public void run() {
        while (!Thread.currentThread().isInterrupted()) {
            try (Connection c = connector.open(); Statement s = c.createStatement()) {
                s.execute("LISTEN " + JobStore.JOB_CHANGED);
                s.execute("LISTEN " + FireStore.TASK_READY);
                reconnected.run();
                PGConnection pg = c.unwrap(PGConnection.class);
                while (!Thread.currentThread().isInterrupted()) {
                    PGNotification[] got = pg.getNotifications(500);
                    if (got == null) continue;
                    for (PGNotification n : got) {
                        if (n.getName().equals(FireStore.TASK_READY)) taskReady.run();
                        else jobChanged.accept(UUID.fromString(n.getParameter()));
                    }
                }
            } catch (Exception e) {
                if (Thread.currentThread().isInterrupted()) return;
                log.warn("listening for notifications failed, trying again in a second: {}", e.toString());
                try { Thread.sleep(1000); } catch (InterruptedException stop) { return; }
            }
        }
    }
}
