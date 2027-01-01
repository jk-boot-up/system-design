package com.jkbootup.leaderboard.store;

/** At least one shard is unreachable or not filled yet, so no answer from the shards would be true. */
public class BoardUnavailableException extends RuntimeException {
    public BoardUnavailableException(String message) { super(message); }
    public BoardUnavailableException(String message, Throwable cause) { super(message, cause); }
}
