package com.jkbootup.locks.table;

/**
 * The answer to a command.
 *
 * @param token  the fencing token when the lock is held by the asker, otherwise 0
 * @param holder the owner label of the present holder, where that helps the asker
 * @param ahead  how many waiters are ahead of the asker when it was queued
 */
public record Result(Status status, long token, String holder, int ahead) {
    public enum Status {
        OK, ALREADY_OPEN, GRANTED, QUEUED, BUSY, RELEASED, NOT_HOLDER, WAIT_ENDED,
        NO_SESSION, FORBIDDEN, OLD_REQUEST, ALREADY_HELD, LIMIT
    }

    public static Result of(Status status) {
        return new Result(status, 0, "", 0);
    }

    public static Result granted(long token) {
        return new Result(Status.GRANTED, token, "", 0);
    }
}
