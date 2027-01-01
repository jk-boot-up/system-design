package com.jkbootup.editor.bus;

import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * A quick word between servers that have the same document open. It may lose messages: nothing that must not be lost travels here. What was stored is
 * found in the log, and a cursor is sent again soon.
 */
public interface DocumentBus {
    void publish(UUID document, String message);

    void subscribe(UUID document);

    void unsubscribe(UUID document);

    void onMessage(BiConsumer<UUID, String> listener);
}
