package com.jkbootup.cache.resp;

/** An error reply. The word in front ("MOVED", "CLUSTERDOWN", "ERR"...) is what programs look at; the rest is for people. */
public record RespError(String message) {
    public String code() {
        int space = message.indexOf(' ');
        return space < 0 ? message : message.substring(0, space);
    }
}
