package com.jkbootup.search;

import java.nio.file.Path;
import java.time.Duration;
import org.springframework.util.unit.DataSize;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** All settings, with the defaults that the documents describe. */
@ConfigurationProperties("search")
public record SearchProperties(Role role, @DefaultValue("2") int shards, String internalToken, String adminToken, @DefaultValue("false") boolean faults,
                               @DefaultValue Leaf leaf, @DefaultValue Root root, @DefaultValue Builder builder) {
    public enum Role { LEAF, ROOT, BUILDER }

    /** {@code searchThreads}: 0 means one for each processor. {@code maxLag}: the leaf reports ready once it is at most this many changes behind the log. */
    public record Leaf(@DefaultValue("0") int shard, @DefaultValue("data/index") Path directory, @DefaultValue("200ms") Duration poll, @DefaultValue("1s") Duration refresh,
                       @DefaultValue("30s") Duration commit, @DefaultValue("10s") Duration rankPoll, @DefaultValue("500") int batch, @DefaultValue("0") int searchThreads,
                       @DefaultValue("1000") long maxLag, @DefaultValue("3s") Duration warmUp) { }

    /** {@code replicas}: one entry per shard, the copies separated by a bar: {@code http://a:8080|http://b:8080}. */
    public record Root(@DefaultValue List<String> replicas, @DefaultValue("400ms") Duration deadline, @DefaultValue("64") int maxConcurrent, @DefaultValue("true") boolean hedging,
                       @DefaultValue("0.1") double hedgeShare, @DefaultValue("10s") Duration cacheTtl, @DefaultValue("16MB") DataSize cacheBytes, @DefaultValue("3s") Duration warmUp) { }

    public record Builder(@DefaultValue("20000") int pages, @DefaultValue("20270101") long seed) { }

    public SearchProperties {
        if (role == null) throw new IllegalArgumentException("SEARCH_ROLE must be leaf, root or builder");
        if (role != Role.BUILDER && (internalToken == null || internalToken.length() < 16)) throw new IllegalArgumentException("SEARCH_INTERNAL_TOKEN needs at least 16 characters");
        if (role == Role.ROOT && (adminToken == null || adminToken.length() < 16)) throw new IllegalArgumentException("SEARCH_ADMIN_TOKEN needs at least 16 characters");
    }
}
