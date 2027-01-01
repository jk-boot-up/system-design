package com.jkbootup.editor.session;

/** Why the server hangs up. Below 4000 come from the WebSocket standard (RFC 6455); a client comes back after those and stays away after 44xx. */
public final class CloseCodes {
    public static final int RESTART = 1012;
    public static final int TRY_AGAIN = 1013;
    public static final int TOO_SLOW = 4008;
    public static final int BAD_MESSAGE = 4400;
    public static final int NOT_SIGNED_IN = 4401;
    public static final int NO_ACCESS = 4403;
    public static final int GONE = 4404;
    public static final int TOO_MANY_MESSAGES = 4429;

    private CloseCodes() { }
}
