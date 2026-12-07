package com.jkbootup.urlshortener.url.link;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * Custom alias rules. Generated keys are exactly 7 characters of [0-9A-Za-z], so a 7-character alias must contain '-' or '_':
 * that keeps the two key spaces disjoint without any collision check against the generator.
 */
public final class AliasPolicy {
    public static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{3,32}");
    private static final Pattern GENERATED_SHAPE = Pattern.compile("[A-Za-z0-9]{7}");
    private static final Set<String> RESERVED = Set.of("api", "admin", "healthz", "actuator", "static", "assets", "favicon", "robots", "login", "logout");

    private AliasPolicy() {}

    public static void validate(String alias) {
        if (!KEY.matcher(alias).matches()) throw new ApiException(400, "INVALID_ALIAS", "alias must be 3-32 characters of A-Z a-z 0-9 _ -");
        if (RESERVED.contains(alias.toLowerCase())) throw new ApiException(400, "INVALID_ALIAS", "alias is reserved");
        if (GENERATED_SHAPE.matcher(alias).matches()) throw new ApiException(400, "INVALID_ALIAS", "a 7-character alias must contain '-' or '_'");
    }
}
