package com.jkbootup.editor.session;

/** One open editor, as a session sees it. Neither method waits for the network. */
public interface Client {
    /** Unique among all servers. */
    String id();

    String user();

    void send(String json);

    void close(int code, String reason);
}
