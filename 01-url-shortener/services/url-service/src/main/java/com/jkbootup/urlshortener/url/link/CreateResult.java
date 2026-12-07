package com.jkbootup.urlshortener.url.link;

/** {@code deleteToken} is only present when the link was just created; a replay cannot reveal it (only its hash is stored). */
public record CreateResult(StoredLink link, String deleteToken, boolean replayed) {}
